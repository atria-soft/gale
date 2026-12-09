package org.atriasoft.gale.window.pick;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.context.ColorPickResult;
import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.Struct;
import org.freedesktop.dbus.annotations.Position;
import org.freedesktop.dbus.connections.base.AbstractConnectionBase;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusExecutionException;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The real dbus-java client against a private {@code dbus-daemon} (skipped when the daemon is not installed) and a fake portal
 * of this test: what goes on the wire, the {@code (ddd)} color as the library gives it, the signal of an impostor that is not
 * read, a portal that errors, and a bus without portal. The private bus has its own configuration without service
 * directories, so the portal of the machine is never started.
 */
@Timeout(60)
class DBusPortalBusTest {
	/** The {@code (ddd)} of the portal. */
	public static final class ColorStruct extends Struct {
		@Position(0)
		private final double red;
		@Position(1)
		private final double green;
		@Position(2)
		private final double blue;

		public ColorStruct(final double red, final double green, final double blue) {
			this.red = red;
			this.green = green;
			this.blue = blue;
		}

		public double getRed() {
			return this.red;
		}

		public double getGreen() {
			return this.green;
		}

		public double getBlue() {
			return this.blue;
		}
	}

	/** The fake portal: answers {@code PickColor} the way a test says. */
	private final class FakePortal implements PortalScreenshot {
		boolean fail = false;
		boolean answerBeforeReply = true;

		@Override
		public String getObjectPath() {
			return "/org/freedesktop/portal/desktop";
		}

		@Override
		public DBusPath PickColor(final String parentWindow, final Map<String, Variant<?>> options) {
			if (this.fail) {
				throw new DBusExecutionException("Spawn.ChildExited");
			}
			final String caller = AbstractConnectionBase.getCallInfo().getSource();
			final String token = String.valueOf(options.get("handle_token").getValue());
			final String path = PortalScreenPicker.requestPath(caller, token);
			try {
				if (this.answerBeforeReply) {
					final Map<String, Variant<?>> results = new HashMap<>();
					results.put("color", new Variant<>(new ColorStruct(1.0, 0.5, 0.25)));
					// an impostor first, on the same path, from another connection
					DBusPortalBusTest.this.impostor.sendMessage(
							new PortalRequest.Response(path, new UInt32(0), Map.of("color", new Variant<>(new ColorStruct(0, 0, 0)))));
					DBusPortalBusTest.this.portal.sendMessage(new PortalRequest.Response(path, new UInt32(0), results));
				}
				return new DBusPath(path);
			} catch (final Exception ex) {
				throw new IllegalStateException(ex);
			}
		}
	}

	@TempDir
	Path dir;
	private Process daemon;
	private String address;
	private DBusConnection portal;
	private DBusConnection impostor;
	private final FakePortal fakePortal = new FakePortal();

	@BeforeEach
	void startBus() throws Exception {
		assumeTrue(Files.isExecutable(Path.of("/usr/bin/dbus-daemon")), "no dbus-daemon here");
		final Path socket = this.dir.resolve("bus");
		final Path config = this.dir.resolve("bus.conf");
		Files.writeString(config, "<!DOCTYPE busconfig PUBLIC \"-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN\" "
				+ "\"http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd\">\n<busconfig><type>session</type>"
				+ "<listen>unix:path=" + socket + "</listen><auth>EXTERNAL</auth><policy context=\"default\">"
				+ "<allow send_destination=\"*\" eavesdrop=\"true\"/><allow eavesdrop=\"true\"/><allow own=\"*\"/></policy>"
				+ "</busconfig>\n", StandardCharsets.UTF_8);
		this.daemon = new ProcessBuilder("/usr/bin/dbus-daemon", "--config-file=" + config, "--nofork", "--print-address")
				.redirectErrorStream(true).start();
		final BufferedReader out = new BufferedReader(new InputStreamReader(this.daemon.getInputStream(), StandardCharsets.UTF_8));
		this.address = out.readLine();
		assertTrue(this.address != null && this.address.startsWith("unix:"), "address of the private bus: " + this.address);
	}

	private void startPortal() throws Exception {
		this.portal = DBusConnectionBuilder.forAddress(this.address).withShared(false).build();
		this.portal.requestBusName(DBusPortalBus.PORTAL);
		this.portal.exportObject("/org/freedesktop/portal/desktop", this.fakePortal);
		this.impostor = DBusConnectionBuilder.forAddress(this.address).withShared(false).build();
	}

	@AfterEach
	void stopBus() throws Exception {
		if (this.portal != null) {
			this.portal.disconnect();
		}
		if (this.impostor != null) {
			this.impostor.disconnect();
		}
		if (this.daemon != null) {
			this.daemon.destroy();
			this.daemon.waitFor(10, TimeUnit.SECONDS);
		}
	}

	private ColorPickResult pick() throws Exception {
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		new PortalScreenPicker(DBusPortalBus.factory(this.address), Duration.ofSeconds(20)).pick(result::complete);
		return result.get(30, TimeUnit.SECONDS);
	}

	@Test
	void theColorOfThePortalIsReadEvenWhenItComesBeforeTheReplyAndAnImpostorSpoke() throws Exception {
		startPortal();
		final ColorPickResult picked = pick();
		assertTrue(picked.isPicked(), picked.toString());
		assertEquals(new Color(1.0f, 0.5f, 0.25f, 1.0f), picked.color());
	}

	@Test
	void aPortalThatErrorsIsUnsupported() throws Exception {
		startPortal();
		this.fakePortal.fail = true;
		assertEquals(ColorPickResult.Status.UNSUPPORTED, pick().status());
	}

	@Test
	void aBusWithoutPortalIsUnsupported() throws Exception {
		assertEquals(ColorPickResult.Status.UNSUPPORTED, pick().status());
	}

	@Test
	void aSilentPortalEndsAsACancelAtTheTimeout() throws Exception {
		startPortal();
		this.fakePortal.answerBeforeReply = false;
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		new PortalScreenPicker(DBusPortalBus.factory(this.address), Duration.ofMillis(500)).pick(result::complete);
		assertEquals(ColorPickResult.Status.CANCELLED, result.get(30, TimeUnit.SECONDS).status());
	}
}
