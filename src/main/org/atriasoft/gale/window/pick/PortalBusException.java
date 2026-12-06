package org.atriasoft.gale.window.pick;

/** A call to the bus or to the portal that did not work: no bus, no portal, an error reply, no reply in time. */
final class PortalBusException extends Exception {
	private static final long serialVersionUID = 1L;

	PortalBusException(final String message) {
		super(message);
	}

	PortalBusException(final String message, final Throwable cause) {
		super(message, cause);
	}
}
