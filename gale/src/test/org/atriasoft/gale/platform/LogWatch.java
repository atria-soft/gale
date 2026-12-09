package org.atriasoft.gale.platform;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Collects what a class logs while a test runs (logback), for the tests of the platform. */
final class LogWatch implements AutoCloseable {
	private final Logger logger;
	private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
	private final Level before;

	LogWatch(final Class<?> source) {
		this.logger = (Logger) LoggerFactory.getLogger(source);
		this.before = this.logger.getLevel();
		this.logger.setLevel(Level.DEBUG);
		this.appender.start();
		this.logger.addAppender(this.appender);
	}

	/** The lines of a level, formatted. */
	List<String> lines(final Level level) {
		final List<String> lines = new ArrayList<>();
		for (final ILoggingEvent event : this.appender.list) {
			if (event.getLevel() == level) {
				lines.add(event.getFormattedMessage());
			}
		}
		return lines;
	}

	/** All the lines, formatted. */
	List<String> all() {
		final List<String> lines = new ArrayList<>();
		for (final ILoggingEvent event : this.appender.list) {
			lines.add(event.getFormattedMessage());
		}
		return lines;
	}

	@Override
	public void close() {
		this.logger.detachAppender(this.appender);
		this.logger.setLevel(this.before);
	}
}
