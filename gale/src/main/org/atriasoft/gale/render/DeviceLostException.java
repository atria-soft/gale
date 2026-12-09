package org.atriasoft.gale.render;

/** The device is gone: GaleContext treats it as a loss of context. */
public class DeviceLostException extends RenderException {
	private static final long serialVersionUID = 1L;

	/**
	 * Build an error.
	 * @param message what happened
	 * @param driverLog log of the driver, may be empty
	 */
	public DeviceLostException(final String message, final String driverLog) {
		super("device", message, driverLog);
	}
}
