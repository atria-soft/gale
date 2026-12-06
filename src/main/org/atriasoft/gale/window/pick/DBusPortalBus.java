package org.atriasoft.gale.window.pick;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBus;
import org.freedesktop.dbus.matchrules.DBusMatchRule;
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;

/**
 * The session bus through dbus-java (pure JDK unix sockets, the {@code dbus-java-transport-native-unixsocket} module): the
 * bus library authenticates, says hello, reads the addresses of the bus (a path or an abstract socket) and bounds its connect
 * and its calls (the connect by {@link #CONNECT_TIMEOUT_MILLIS}, a call by the library's own reply timeout, 20 s).
 */
final class DBusPortalBus implements PortalBus {
	/** The name of the portal service. */
	static final String PORTAL = "org.freedesktop.portal.Desktop";
	private static final String PORTAL_PATH = "/org/freedesktop/portal/desktop";
	private static final int CONNECT_TIMEOUT_MILLIS = 5000;

	private final DBusConnection connection;

	private DBusPortalBus(final DBusConnection connection) {
		this.connection = connection;
	}

	/**
	 * The address of the session bus named by an environment: {@code DBUS_SESSION_BUS_ADDRESS}, or else the socket
	 * {@code $XDG_RUNTIME_DIR/bus} (or {@code /run/user/<uid>/bus}) when it exists, the address of a systemd user session.
	 * @param environment the environment variables ({@code System.getenv()})
	 * @param userId the numeric id of the user, for the default path; -1 when unknown
	 * @return a D-Bus address, or null when no bus is known
	 */
	static String sessionBusAddress(final Map<String, String> environment, final long userId) {
		final String address = environment.get("DBUS_SESSION_BUS_ADDRESS");
		if (address != null && !address.isBlank()) {
			return address;
		}
		final String runtime = environment.get("XDG_RUNTIME_DIR");
		final Path fallback;
		if (runtime != null && !runtime.isEmpty()) {
			fallback = Path.of(runtime, "bus");
		} else if (userId >= 0) {
			fallback = Path.of("/run/user/" + userId + "/bus");
		} else {
			return null;
		}
		return Files.exists(fallback) ? "unix:path=" + fallback : null;
	}

	/**
	 * Whether an address can be tried: it exists, and when it names a socket file, the file is there. An abstract socket or
	 * another kind of address is tried by the library, which says whether it can use it.
	 * @param address a D-Bus address, or null
	 * @return true when worth a connection
	 */
	static boolean isUsable(final String address) {
		if (address == null || address.isBlank()) {
			return false;
		}
		boolean named = false;
		for (final String candidate : address.split(";")) {
			if (!candidate.startsWith("unix:")) {
				return true;
			}
			for (final String part : candidate.substring(5).split(",")) {
				if (part.startsWith("path=")) {
					named = true;
					if (Files.exists(Path.of(unescape(part.substring(5))))) {
						return true;
					}
				} else if (part.startsWith("abstract=") || part.startsWith("dir=") || part.startsWith("tmpdir=")
						|| part.startsWith("runtime=")) {
					return true;
				}
			}
		}
		return !named;
	}

	/** The value of a D-Bus address with its {@code %xx} escapes decoded. */
	private static String unescape(final String value) {
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (int i = 0; i < value.length(); i++) {
			final char c = value.charAt(i);
			if (c == '%' && i + 2 < value.length() && Character.digit(value.charAt(i + 1), 16) >= 0
					&& Character.digit(value.charAt(i + 2), 16) >= 0) {
				out.write(Integer.parseInt(value.substring(i + 1, i + 3), 16));
				i += 2;
			} else {
				final byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
				out.write(bytes, 0, bytes.length);
			}
		}
		return out.toString(StandardCharsets.UTF_8);
	}

	/**
	 * The numeric id of the user running the process.
	 * @return the uid, or -1 when it cannot be read (not a unix system)
	 */
	static long currentUserId() {
		try {
			final Object uid = Files.getAttribute(Path.of("/proc/self"), "unix:uid");
			return uid instanceof final Integer value ? value.longValue() : -1;
		} catch (final IOException | RuntimeException ex) {
			return -1;
		}
	}

	/**
	 * The factory of the session bus at an address.
	 * @param address a D-Bus address, or null for no bus
	 * @return the factory
	 */
	static PortalBusFactory factory(final String address) {
		return new PortalBusFactory() {
			@Override
			public boolean isAvailable() {
				return isUsable(address);
			}

			@Override
			public PortalBus open() throws PortalBusException {
				return connect(address);
			}
		};
	}

	/**
	 * Connect to a bus.
	 * @param address a D-Bus address
	 * @return the connection
	 * @throws PortalBusException when the bus cannot be reached in {@value #CONNECT_TIMEOUT_MILLIS} ms
	 */
	static PortalBus connect(final String address) throws PortalBusException {
		try {
			final DBusConnectionBuilder builder = DBusConnectionBuilder.forAddress(address).withShared(false);
			builder.transportConfig().withTimeout(CONNECT_TIMEOUT_MILLIS);
			return new DBusPortalBus(builder.build());
		} catch (final DBusException | RuntimeException ex) {
			throw new PortalBusException("the session bus cannot be used: " + ex.getMessage(), ex);
		}
	}

	@Override
	public String uniqueName() {
		return this.connection.getUniqueName();
	}

	@Override
	public String portalOwner() throws PortalBusException {
		try {
			String owner = ownerOrNull();
			if (owner == null) {
				// the portal is started on demand by the bus (D-Bus activation)
				final DBus bus = this.connection.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus.class);
				bus.StartServiceByName(PORTAL, new UInt32(0));
				owner = ownerOrNull();
			}
			if (owner == null) {
				throw new PortalBusException("no portal on the session bus");
			}
			return owner;
		} catch (final DBusException | RuntimeException ex) {
			throw new PortalBusException("no portal on the session bus: " + ex.getMessage(), ex);
		}
	}

	private String ownerOrNull() {
		try {
			return this.connection.getDBusOwnerName(PORTAL);
		} catch (final RuntimeException ex) {
			// NameHasNoOwner: nobody has the name yet
			return null;
		}
	}

	@Override
	public void subscribeResponse(final String sender, final String requestPath, final Consumer<PortalReply> onReply)
			throws PortalBusException {
		try {
			final DBusMatchRule rule = DBusMatchRuleBuilder.create().withType(PortalRequest.Response.class).withSender(sender)
					.withPath(requestPath).build();
			this.connection.addSigHandler(rule, (final PortalRequest.Response signal) -> {
				final Map<String, Object> results = new HashMap<>();
				if (signal.results != null) {
					for (final Map.Entry<String, Variant<?>> entry : signal.results.entrySet()) {
						results.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().getValue());
					}
				}
				onReply.accept(new PortalReply(signal.getSource(), signal.response.longValue(), results));
			});
		} catch (final DBusException | RuntimeException ex) {
			throw new PortalBusException("cannot listen for the answer of the portal: " + ex.getMessage(), ex);
		}
	}

	@Override
	public String pickColor(final String token) throws PortalBusException {
		try {
			final PortalScreenshot screenshot = this.connection.getRemoteObject(PORTAL, PORTAL_PATH, PortalScreenshot.class);
			final Map<String, Variant<?>> options = new HashMap<>();
			options.put("handle_token", new Variant<>(token));
			final DBusPath handle = screenshot.PickColor("", options);
			return handle.getPath();
		} catch (final DBusException | RuntimeException ex) {
			throw new PortalBusException("the portal has no color picker: " + ex.getMessage(), ex);
		}
	}

	@Override
	public void close() {
		this.connection.disconnect();
	}
}
