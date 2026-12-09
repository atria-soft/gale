package org.atriasoft.gale.window.pick;

import java.util.function.Consumer;

/**
 * The few calls of a session bus that {@link PortalScreenPicker} needs, so that its logic is tested without a bus: the
 * real one is {@link DBusPortalBus} (dbus-java). A bus is used by the thread of one pick, except {@link #close()}, which any
 * thread may call to end the request (the portal closes the requests of a caller that disconnects).
 */
interface PortalBus extends AutoCloseable {
	/**
	 * The name of this connection on the bus.
	 * @return the unique name, like {@code :1.42}
	 */
	String uniqueName();

	/**
	 * The unique name of the process that owns the portal service, which the bus starts when it is not running.
	 * @return the unique name of the portal
	 * @throws PortalBusException when there is no portal on this bus
	 */
	String portalOwner() throws PortalBusException;

	/**
	 * Listen for the {@code org.freedesktop.portal.Request.Response} signal of a request: the bus is told (AddMatch) before
	 * this returns, so a call made after cannot lose its answer.
	 * @param sender the unique name the signal must come from
	 * @param requestPath the object path of the request
	 * @param onReply called, from a thread of the bus library, for each signal
	 * @throws PortalBusException when the listening cannot be set
	 */
	void subscribeResponse(String sender, String requestPath, Consumer<PortalReply> onReply) throws PortalBusException;

	/**
	 * Call {@code org.freedesktop.portal.Screenshot.PickColor} of the portal.
	 * @param token the {@code handle_token} option: it makes the path of the request known before the call
	 * @return the path of the request the portal made
	 * @throws PortalBusException when the portal answers with an error or does not answer in time
	 */
	String pickColor(String token) throws PortalBusException;

	/** Disconnect, which ends any request still open. */
	@Override
	void close();
}
