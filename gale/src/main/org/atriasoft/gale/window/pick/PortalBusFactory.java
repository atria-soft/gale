package org.atriasoft.gale.window.pick;

/** Where to find a session bus and how to connect to it; tests give a fake one. */
interface PortalBusFactory {
	/**
	 * Whether a session bus is known and reachable at first sight (no connection is made).
	 * @return true when {@link #open()} is worth a try
	 */
	boolean isAvailable();

	/**
	 * Connect to the session bus.
	 * @return the connection
	 * @throws PortalBusException when the bus cannot be reached in time
	 */
	PortalBus open() throws PortalBusException;
}
