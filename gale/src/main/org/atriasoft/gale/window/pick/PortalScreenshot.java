package org.atriasoft.gale.window.pick;

import java.util.Map;

import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.types.Variant;

/**
 * The {@code org.freedesktop.portal.Screenshot} interface of the freedesktop portal, as dbus-java reads it: only the call of
 * the color picker. Public because dbus-java builds the proxy and reads the methods by reflection; not an API of gale.
 */
@DBusInterfaceName("org.freedesktop.portal.Screenshot")
public interface PortalScreenshot extends DBusInterface {
	/**
	 * Ask the desktop to pick a color on the screen.
	 * @param parentWindow the window of the caller, {@code ""} for none
	 * @param options the options of the call ({@code handle_token})
	 * @return the path of the request object, which later emits {@code Response}
	 */
	DBusPath PickColor(String parentWindow, Map<String, Variant<?>> options);
}
