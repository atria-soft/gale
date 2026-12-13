package org.atriasoft.gale.diag;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * How the machine is powered, from sysfs (doc/RUNTIME.md, "Diagnostics"): on the mains or on battery
 * ({@code /sys/class/power_supply}), the platform profile ({@code /sys/firmware/acpi/platform_profile}), the governor, the driver
 * and the energy preference of the processor ({@code /sys/devices/system/cpu/cpu0/cpufreq}). Each part is empty when the file is
 * missing (a desktop without battery, a kernel without profile).
 * @param supplies whether a mains or USB supply exists (a desktop may have none listed)
 * @param acOnline whether one of them is online
 * @param battery whether a battery of the system exists (the ones of devices, a mouse, are left out)
 * @param batteryStatus its status ({@code Charging}, {@code Discharging}, {@code Full}, {@code Not charging}), empty without battery
 * @param batteryPercent its charge, -1 when unknown
 * @param platformProfile the ACPI platform profile ({@code low-power}, {@code balanced}, {@code performance}...), empty when none
 * @param governor the frequency governor of the first processor, empty when unknown
 * @param cpufreqDriver the frequency driver ({@code amd-pstate-epp}, {@code intel_pstate}, {@code acpi-cpufreq}), empty when unknown
 * @param energyPreference the energy performance preference ({@code power}, {@code balance_power}...), empty when none
 */
public record PowerState(boolean supplies, boolean acOnline, boolean battery, String batteryStatus, int batteryPercent, String platformProfile,
		String governor, String cpufreqDriver, String energyPreference) {
	/** The platform profiles of a power saver. */
	private static final Set<String> SAVING_PROFILES = Set.of("low-power", "quiet", "cool");
	/** The frequency drivers whose {@code powersave} governor is their normal policy (it follows the load, not the lowest frequency). */
	private static final Set<String> ACTIVE_DRIVERS = Set.of("intel_pstate", "amd-pstate-epp");

	/**
	 * Read the power state of this machine.
	 * @return the state
	 */
	public static PowerState read() {
		return PowerState.read(Path.of("/"));
	}

	/**
	 * Read the power state under a root (the tests give a folder shaped as sysfs).
	 * @param root the root of the file system
	 * @return the state
	 */
	static PowerState read(final Path root) {
		boolean supplies = false;
		boolean online = false;
		boolean battery = false;
		String status = "";
		int percent = -1;
		final List<Path> entries = new ArrayList<>();
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(root.resolve("sys/class/power_supply"))) {
			for (final Path entry : stream) {
				entries.add(entry);
			}
		} catch (final IOException | RuntimeException e) {
			// no power supply listed
		}
		entries.sort(null);
		for (final Path entry : entries) {
			final String type = SystemProbe.readFirst(entry.resolve("type"));
			if (type.equals("Mains") || type.equals("USB")) {
				supplies = true;
				online |= SystemProbe.readFirst(entry.resolve("online")).equals("1");
			} else if (type.equals("Battery") && !SystemProbe.readFirst(entry.resolve("scope")).equals("Device") && !battery) {
				battery = true;
				status = SystemProbe.readFirst(entry.resolve("status"));
				try {
					percent = Integer.parseInt(SystemProbe.readFirst(entry.resolve("capacity")));
				} catch (final NumberFormatException e) {
					percent = -1;
				}
			}
		}
		final Path cpufreq = root.resolve("sys/devices/system/cpu/cpu0/cpufreq");
		return new PowerState(supplies, online, battery, status, percent, SystemProbe.readFirst(root.resolve("sys/firmware/acpi/platform_profile")),
				SystemProbe.readFirst(cpufreq.resolve("scaling_governor")), SystemProbe.readFirst(cpufreq.resolve("scaling_driver")),
				SystemProbe.readFirst(cpufreq.resolve("energy_performance_preference")));
	}

	/**
	 * Whether the machine runs on its battery: a battery that discharges, and no supply online.
	 * @return true on battery
	 */
	public boolean onBattery() {
		return this.battery && !this.acOnline && (this.batteryStatus.equals("Discharging") || !this.supplies);
	}

	/**
	 * The {@code Power:} line.
	 * @return for example {@code Power: on AC (battery 87 %, Charging), platform profile balanced, CPU governor powersave (amd-pstate-epp), energy preference balance_performance}
	 */
	public String line() {
		final StringBuilder text = new StringBuilder("Power: ");
		if (this.onBattery()) {
			text.append("on battery (").append(this.percentText()).append(", ").append(this.batteryStatus.isEmpty() ? "status unknown" : this.batteryStatus)
					.append(')');
		} else if (this.battery) {
			text.append("on AC (battery ").append(this.percentText()).append(", ").append(this.batteryStatus.isEmpty() ? "status unknown" : this.batteryStatus)
					.append(')');
		} else if (this.supplies) {
			text.append("on AC (no battery)");
		} else {
			text.append("no power supply listed (a desktop)");
		}
		text.append(", platform profile ").append(this.platformProfile.isEmpty() ? "none" : this.platformProfile);
		text.append(", CPU governor ").append(this.governor.isEmpty() ? "unknown" : this.governor);
		if (!this.cpufreqDriver.isEmpty()) {
			text.append(" (").append(this.cpufreqDriver).append(')');
		}
		if (!this.energyPreference.isEmpty()) {
			text.append(", energy preference ").append(this.energyPreference);
		}
		return text.toString();
	}

	/**
	 * What slows the machine down, one advice each (logged at WARN after {@code Advice: }).
	 * @return the advice, empty when nothing
	 */
	public List<String> advice() {
		final List<String> advice = new ArrayList<>();
		if (this.onBattery()) {
			advice.add("running on battery (" + this.percentText() + "): the system may lower the clocks of the processor and of the graphics card;"
					+ " plug the power in for the best frame rate");
		}
		if (PowerState.SAVING_PROFILES.contains(this.platformProfile)) {
			advice.add("the platform profile is '" + this.platformProfile + "' (power saver): the processor and the graphics card run slower;"
					+ " choose 'balanced' or 'performance' (powerprofilesctl set balanced)");
		} else if (this.energyPreference.equals("power")) {
			advice.add("the energy preference of the processor is 'power' (power saver): it runs slower; choose a balanced or performance power profile");
		}
		if (this.governor.equals("powersave") && !this.cpufreqDriver.isEmpty() && !PowerState.ACTIVE_DRIVERS.contains(this.cpufreqDriver)) {
			advice.add("the CPU governor is 'powersave' with " + this.cpufreqDriver + ": the processor stays at its lowest frequency;"
					+ " choose 'schedutil' or 'performance'");
		}
		return advice;
	}

	private String percentText() {
		return this.batteryPercent >= 0 ? this.batteryPercent + " %" : "charge unknown";
	}
}
