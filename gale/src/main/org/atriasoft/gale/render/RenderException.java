package org.atriasoft.gale.render;

/** Creation impossible (link, incomplete framebuffer, memory, format absent from the capabilities): label and driver log. */
public class RenderException extends RuntimeException {
	private static final long serialVersionUID = 1L;

	private final String objectLabel;
	private final String driverLog;

	/**
	 * Build an error.
	 * @param objectLabel label of the object that could not be made
	 * @param message what went wrong
	 * @param driverLog log of the driver, may be empty
	 */
	public RenderException(final String objectLabel, final String message, final String driverLog) {
		super(objectLabel + ": " + message + (driverLog == null || driverLog.isEmpty() ? "" : "\n" + driverLog));
		this.objectLabel = objectLabel;
		this.driverLog = driverLog == null ? "" : driverLog;
	}

	/**
	 * Label of the object that could not be made.
	 * @return the label
	 */
	public String objectLabel() {
		return this.objectLabel;
	}

	/**
	 * Log of the driver.
	 * @return the log, empty when none
	 */
	public String driverLog() {
		return this.driverLog;
	}
}
