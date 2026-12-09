package org.atriasoft.gale.platform;

/** The provider of the null platform: priority 0, always available. */
public final class NullPlatformProvider implements PlatformProvider {
	/** The name of the null platform. */
	public static final String NAME = "null";

	@Override
	public String name() {
		return NullPlatformProvider.NAME;
	}

	@Override
	public int priority() {
		return 0;
	}

	@Override
	public PlatformDriver open() {
		return NullPlatform.INSTANCE;
	}
}
