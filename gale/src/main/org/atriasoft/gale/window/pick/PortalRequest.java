package org.atriasoft.gale.window.pick;

import java.util.Map;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.messages.DBusSignal;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;

/**
 * The {@code org.freedesktop.portal.Request} interface of the freedesktop portal: the {@code Response} signal that ends a
 * request. Public because dbus-java builds the signal by reflection; not an API of gale.
 */
@DBusInterfaceName("org.freedesktop.portal.Request")
public interface PortalRequest extends DBusInterface {
	/** The end of a request: a code (0 done, 1 cancelled by the user, 2 anything else) and the results. */
	class Response extends DBusSignal {
		/** The code of the end. */
		public final UInt32 response;
		/** The results of the request ({@code color} for a pick). */
		public final Map<String, Variant<?>> results;

		/**
		 * Read a signal received.
		 * @param path the path of the request
		 * @param response the code
		 * @param results the results
		 * @throws DBusException never for a received signal
		 */
		public Response(final String path, final UInt32 response, final Map<String, Variant<?>> results) throws DBusException {
			super(path, response, results);
			this.response = response;
			this.results = results;
		}
	}
}
