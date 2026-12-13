package org.atriasoft.gale.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The Power: line and its advice, read from a folder shaped as sysfs. */
class PowerStateTest {
	@TempDir
	Path root;

	private void write(final String path, final String value) throws IOException {
		final Path file = this.root.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, value + "\n");
	}

	private void laptop(final String acOnline, final String status, final String capacity) throws IOException {
		write("sys/class/power_supply/ACAD/type", "Mains");
		write("sys/class/power_supply/ACAD/online", acOnline);
		write("sys/class/power_supply/BAT1/type", "Battery");
		write("sys/class/power_supply/BAT1/status", status);
		write("sys/class/power_supply/BAT1/capacity", capacity);
		// the battery of a wireless mouse is not the machine's
		write("sys/class/power_supply/hidpp_battery_0/type", "Battery");
		write("sys/class/power_supply/hidpp_battery_0/scope", "Device");
		write("sys/class/power_supply/hidpp_battery_0/status", "Discharging");
	}

	@Test
	void aLaptopOnItsBatteryIsWarned() throws IOException {
		laptop("0", "Discharging", "54");
		write("sys/firmware/acpi/platform_profile", "balanced");
		write("sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "powersave");
		write("sys/devices/system/cpu/cpu0/cpufreq/scaling_driver", "amd-pstate-epp");
		write("sys/devices/system/cpu/cpu0/cpufreq/energy_performance_preference", "balance_performance");
		final PowerState power = PowerState.read(this.root);
		assertTrue(power.onBattery());
		assertEquals("Power: on battery (54 %, Discharging), platform profile balanced, CPU governor powersave (amd-pstate-epp), energy preference"
				+ " balance_performance", power.line());
		final List<String> advice = power.advice();
		assertEquals(1, advice.size(), "powersave is the normal policy of amd-pstate-epp: " + advice);
		assertTrue(advice.get(0).startsWith("running on battery (54 %)"), advice.get(0));
	}

	@Test
	void aLaptopOnTheMainsIsNotWarned() throws IOException {
		laptop("1", "Charging", "87");
		final PowerState power = PowerState.read(this.root);
		assertFalse(power.onBattery());
		assertEquals("Power: on AC (battery 87 %, Charging), platform profile none, CPU governor unknown", power.line());
		assertTrue(power.advice().isEmpty());
	}

	@Test
	void aPowerSaverProfileAndAPinnedGovernorAreWarned() throws IOException {
		write("sys/class/power_supply/AC/type", "Mains");
		write("sys/class/power_supply/AC/online", "1");
		write("sys/firmware/acpi/platform_profile", "low-power");
		write("sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "powersave");
		write("sys/devices/system/cpu/cpu0/cpufreq/scaling_driver", "acpi-cpufreq");
		final PowerState power = PowerState.read(this.root);
		assertEquals("Power: on AC (no battery), platform profile low-power, CPU governor powersave (acpi-cpufreq)", power.line());
		final List<String> advice = power.advice();
		assertEquals(2, advice.size(), advice.toString());
		assertTrue(advice.get(0).contains("'low-power' (power saver)"), advice.get(0));
		assertTrue(advice.get(1).contains("lowest frequency"), advice.get(1));
	}

	@Test
	void theEnergyPreferenceOfAPowerSaverIsWarnedWithoutProfile() throws IOException {
		write("sys/devices/system/cpu/cpu0/cpufreq/energy_performance_preference", "power");
		final List<String> advice = PowerState.read(this.root).advice();
		assertEquals(1, advice.size(), advice.toString());
		assertTrue(advice.get(0).contains("'power'"), advice.get(0));
	}

	@Test
	void nothingListedIsADesktop() {
		final PowerState power = PowerState.read(this.root.resolve("nothing"));
		assertFalse(power.onBattery());
		assertEquals("Power: no power supply listed (a desktop), platform profile none, CPU governor unknown", power.line());
		assertTrue(power.advice().isEmpty());
	}
}
