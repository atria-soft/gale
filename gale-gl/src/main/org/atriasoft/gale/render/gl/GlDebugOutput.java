package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.atriasoft.gale.render.gl.ffi.Gl;
import org.atriasoft.gale.render.gl.ffi.GlFunctions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The debug output of an OpenGL context under {@code -Dgale.debug=true} (lot S5.9, doc/SDL_S5.md section 3.6), the counterpart of the
 * Vulkan side's {@code VkDebugMessenger}: the callback of {@code glDebugMessageCallback}, an upcall that the driver calls on the thread of
 * the faulty call (the output is synchronous), so the Java stack logged with each error and warning names the call of the API that caused
 * it. It catches everything (an exception out of an upcall kills the JVM) and counts the messages per severity. High severity messages
 * are logged as errors, medium ones as warnings, low ones at the debug level, notifications at the trace level; a message that repeats
 * (same source, type and id) is logged {@value #LOGGED_PER_MESSAGE} times, then only counted, so a faulty call made every frame does not
 * flood the journal. The labels of the objects ({@code glObjectLabel}) are remembered: a message that names an object by its number
 * ({@code texture 7}, {@code buffer 3}...) is logged with its label.
 * <p>
 * The functions the callback is set on must be a table made without critical calls (the generated {@code glDebugMessageCallback} refuses
 * a critical one). The upcall stub lives in the arena given at the creation, which the owner closes after {@link #remove}.
 */
public final class GlDebugOutput {
	private static final Logger LOGGER = LoggerFactory.getLogger(GlDebugOutput.class);
	/** {@code void GLDEBUGPROC(GLenum source, GLenum type, GLuint id, GLenum severity, GLsizei length, const GLchar *message, const void *userParam)}. */
	private static final FunctionDescriptor CALLBACK = FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
			ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
	/** Times a message is logged (by its source, type and id) before it is only counted. */
	static final int LOGGED_PER_MESSAGE = 3;
	/** Distinct messages whose repeats are followed; past that, a new message is always logged (they are not noise: there are too many kinds). */
	private static final int MAX_FOLLOWED = 4096;
	/** Messages kept for {@link #problems()}. */
	private static final int KEPT_PROBLEMS = 1024;
	/** Notifications kept for {@link #notes()}. */
	private static final int KEPT_NOTES = 64;
	/** Longest message read, in bytes (the drivers' are far shorter: GL_MAX_DEBUG_MESSAGE_LENGTH is 1024 or more). */
	private static final int MAX_MESSAGE_BYTES = 4096;
	/** Labels remembered at most; past that they are forgotten (a debug aid, not a registry). */
	private static final int MAX_LABELS = 1 << 16;
	/** An object named by its number in a message: the kind, then the number. */
	private static final Pattern OBJECT = Pattern.compile("\\b(buffer|texture|framebuffer|renderbuffer|program|shader|vertex array|sampler)\\W{0,3}(\\d+)",
			Pattern.CASE_INSENSITIVE);

	private final MemorySegment stub;
	private final AtomicInteger high = new AtomicInteger();
	private final AtomicInteger medium = new AtomicInteger();
	private final AtomicInteger low = new AtomicInteger();
	private final AtomicInteger notifications = new AtomicInteger();
	/** The messages of type error, whatever their severity. */
	private final AtomicInteger errors = new AtomicInteger();
	private final Map<Long, String> labels = new ConcurrentHashMap<>();
	private final Map<MessageKey, Integer> followed = new HashMap<>();
	private final List<String> problems = new ArrayList<>();
	private final List<String> notes = new ArrayList<>();
	/** The debug groups open, outermost first: where in the frame a message comes from (the driver's text names the call, not the pass). */
	private final List<String> groups = new ArrayList<>();
	private boolean installed;

	/**
	 * Make the callback.
	 * @param arena owns the upcall stub: it must outlive the callback, set with {@link #install} and taken away by {@link #remove}
	 */
	GlDebugOutput(final Arena arena) {
		try {
			final MethodHandle target = MethodHandles.lookup()
					.findVirtual(GlDebugOutput.class, "callback", MethodType.methodType(void.class, int.class, int.class, int.class, int.class, int.class,
							MemorySegment.class, MemorySegment.class))
					.bindTo(this);
			this.stub = Linker.nativeLinker().upcallStub(target, GlDebugOutput.CALLBACK, arena);
		} catch (final NoSuchMethodException | IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Turn the debug output on, synchronous, and give the driver the callback. On the render thread, with the context current.
	 * @param gl the functions of the context, a table without critical calls
	 * @throws IllegalStateException when the table is critical (the generated function refuses)
	 */
	void install(final GlFunctions gl) {
		gl.glEnable(Gl.GL_DEBUG_OUTPUT);
		gl.glEnable(Gl.GL_DEBUG_OUTPUT_SYNCHRONOUS);
		gl.glDebugMessageCallback(this.stub, MemorySegment.NULL);
		this.installed = true;
	}

	/**
	 * Take the callback away before the stub is freed. On the render thread, with the context current; nothing when it was never installed.
	 * @param gl the functions of the context
	 * @param current the callback the context has now ({@code GL_DEBUG_CALLBACK_FUNCTION}): only ours is taken away
	 */
	void remove(final GlFunctions gl, final long current) {
		if (!this.installed) {
			return;
		}
		this.installed = false;
		if (current != this.stub.address()) {
			// the callback is not ours any more: it is not taken away
			return;
		}
		gl.glDebugMessageCallback(MemorySegment.NULL, MemorySegment.NULL);
		gl.glDisable(Gl.GL_DEBUG_OUTPUT);
	}

	/**
	 * Remember the label of an object, to name it in the messages that name it by its number. Called by the device when it labels an object.
	 * @param identifier the kind ({@code GL_BUFFER}...)
	 * @param name the number of the object
	 * @param label the label
	 */
	void label(final int identifier, final int name, final String label) {
		if (this.labels.size() >= GlDebugOutput.MAX_LABELS) {
			this.labels.clear();
		}
		this.labels.put(GlDebugOutput.key(identifier, name), label);
	}

	/**
	 * A debug group opens ({@code CommandEncoder.pushDebugGroup}): the messages that follow say they are in it.
	 * @param label its name
	 */
	void pushGroup(final String label) {
		synchronized (this.groups) {
			this.groups.add(label);
		}
	}

	/** The innermost debug group closes (nothing when none is open). */
	void popGroup() {
		synchronized (this.groups) {
			if (!this.groups.isEmpty()) {
				this.groups.remove(this.groups.size() - 1);
			}
		}
	}

	/** @return " [in debug group a > b]", outermost first, empty when none is open */
	private String groupText() {
		synchronized (this.groups) {
			return this.groups.isEmpty() ? "" : " [in debug group " + String.join(" > ", this.groups) + "]";
		}
	}

	/** @return the address of the upcall stub, what {@code GL_DEBUG_CALLBACK_FUNCTION} answers while it is set */
	long stubAddress() {
		return this.stub.address();
	}

	private static long key(final int identifier, final int name) {
		return ((long) identifier << 32) | (name & 0xFFFFFFFFL);
	}

	/**
	 * Called by the driver (through the upcall stub), on the thread of the call that caused the message. Never throws: the count of the
	 * severity comes first and cannot fail, whatever the text does.
	 */
	void callback(final int source, final int type, final int id, final int severity, final int length, final MemorySegment message,
			final MemorySegment userParam) {
		try {
			if (type == Gl.GL_DEBUG_TYPE_ERROR) {
				this.errors.incrementAndGet();
			}
			final AtomicInteger counter = severity == Gl.GL_DEBUG_SEVERITY_HIGH ? this.high
					: severity == Gl.GL_DEBUG_SEVERITY_MEDIUM ? this.medium : severity == Gl.GL_DEBUG_SEVERITY_LOW ? this.low : this.notifications;
			counter.incrementAndGet();
			final boolean wanted = severity == Gl.GL_DEBUG_SEVERITY_HIGH ? GlDebugOutput.LOGGER.isErrorEnabled()
					: severity == Gl.GL_DEBUG_SEVERITY_MEDIUM ? GlDebugOutput.LOGGER.isWarnEnabled()
							: severity == Gl.GL_DEBUG_SEVERITY_LOW ? GlDebugOutput.LOGGER.isDebugEnabled() : GlDebugOutput.LOGGER.isTraceEnabled();
			final int seen = this.countCopy(new MessageKey(source, type, id & 0xFFFFFFFFL));
			if (seen > GlDebugOutput.LOGGED_PER_MESSAGE || !wanted) {
				// only counted: no text read, no regex, nothing kept
				return;
			}
			final String named = this.nameObjects(GlDebugOutput.read(message, length));
			final String line = "[" + GlDebugOutput.sourceName(source) + " " + GlDebugOutput.typeName(type) + " " + id + "] " + named + this.groupText();
			final String suffix = seen == GlDebugOutput.LOGGED_PER_MESSAGE ? " (further copies of this message are only counted)" : "";
			if (severity == Gl.GL_DEBUG_SEVERITY_HIGH) {
				this.keep(this.problems, GlDebugOutput.KEPT_PROBLEMS, "HIGH " + line);
				GlDebugOutput.LOGGER.error("OpenGL: {}{}", line, suffix, new Throwable("Java stack of the call"));
			} else if (severity == Gl.GL_DEBUG_SEVERITY_MEDIUM) {
				this.keep(this.problems, GlDebugOutput.KEPT_PROBLEMS, "MEDIUM " + line);
				GlDebugOutput.LOGGER.warn("OpenGL: {}{}", line, suffix, new Throwable("Java stack of the call"));
			} else if (severity == Gl.GL_DEBUG_SEVERITY_LOW) {
				this.keep(this.problems, GlDebugOutput.KEPT_PROBLEMS, "LOW " + line);
				GlDebugOutput.LOGGER.debug("OpenGL: {}{}", line, suffix);
			} else {
				this.keep(this.notes, GlDebugOutput.KEPT_NOTES, line);
				GlDebugOutput.LOGGER.trace("OpenGL: {}{}", line, suffix);
			}
		} catch (final Throwable error) {
			try {
				GlDebugOutput.LOGGER.error("the OpenGL debug callback failed", error);
			} catch (final Throwable ignored) {
				// nothing may leave an upcall
			}
		}
	}

	/** What makes two messages the same: the id is taken unsigned, so no bit of one field reaches another. */
	record MessageKey(int source, int type, long id) {
	}

	/**
	 * Count a copy of a message, to log only the first ones: a faulty call made every frame must not flood the journal.
	 * @return the number of this copy (1 for the first); 1 for every new message once {@value #MAX_FOLLOWED} are followed
	 */
	private int countCopy(final MessageKey key) {
		synchronized (this.followed) {
			if (this.followed.size() >= GlDebugOutput.MAX_FOLLOWED && !this.followed.containsKey(key)) {
				return 1;
			}
			return this.followed.merge(key, 1, Integer::sum);
		}
	}

	/**
	 * The message with the labels of the objects it names by number appended: {@code ... texture 7 ... [texture 7 = "ui atlas"]}.
	 * @param text the message of the driver
	 * @return the message, as it came when it names no labelled object
	 */
	String nameObjects(final String text) {
		if (this.labels.isEmpty()) {
			return text;
		}
		final Matcher matcher = GlDebugOutput.OBJECT.matcher(text);
		StringBuilder names = null;
		while (matcher.find()) {
			final int identifier = GlDebugOutput.identifierOf(matcher.group(1));
			final int name;
			try {
				name = Integer.parseInt(matcher.group(2));
			} catch (final NumberFormatException e) {
				continue;
			}
			final String label = this.labels.get(GlDebugOutput.key(identifier, name));
			if (label != null) {
				names = names == null ? new StringBuilder(text) : names;
				names.append(" [").append(matcher.group(1).toLowerCase()).append(' ').append(name).append(" = \"").append(label).append("\"]");
			}
		}
		return names == null ? text : names.toString();
	}

	private static int identifierOf(final String kind) {
		return switch (kind.toLowerCase()) {
			case "buffer" -> Gl.GL_BUFFER;
			case "texture" -> Gl.GL_TEXTURE;
			case "framebuffer" -> Gl.GL_FRAMEBUFFER;
			case "renderbuffer" -> Gl.GL_RENDERBUFFER;
			case "program" -> Gl.GL_PROGRAM;
			case "shader" -> Gl.GL_SHADER;
			case "vertex array" -> Gl.GL_VERTEX_ARRAY;
			default -> Gl.GL_SAMPLER;
		};
	}

	/**
	 * The text of a message.
	 * @param message the driver's bytes
	 * @param length the length without the terminator, negative when the text is null-terminated
	 * @return the text, cut to 4096 bytes
	 */
	static String read(final MemorySegment message, final int length) {
		if (message.address() == 0) {
			return "";
		}
		final long bytes;
		final MemorySegment all;
		if (length >= 0) {
			long size = Math.min(length, GlDebugOutput.MAX_MESSAGE_BYTES);
			all = message.reinterpret(size);
			// the length may include the terminator (some drivers): it is not text
			while (size > 0 && all.get(ValueLayout.JAVA_BYTE, size - 1) == 0) {
				size--;
			}
			bytes = size;
		} else {
			all = message.reinterpret(Long.MAX_VALUE);
			long end = 0;
			while (end < GlDebugOutput.MAX_MESSAGE_BYTES && all.get(ValueLayout.JAVA_BYTE, end) != 0) {
				end++;
			}
			bytes = end;
		}
		final byte[] copy = new byte[(int) bytes];
		MemorySegment.copy(all, ValueLayout.JAVA_BYTE, 0L, copy, 0, copy.length);
		return new String(copy, StandardCharsets.UTF_8).strip();
	}

	private void keep(final List<String> list, final int kept, final String text) {
		synchronized (this.problems) {
			if (list.size() == kept) {
				list.remove(0);
			}
			list.add(text);
		}
	}

	/**
	 * The name of a source of a message.
	 * @param source {@code GL_DEBUG_SOURCE_*}
	 * @return its name
	 */
	static String sourceName(final int source) {
		return switch (source) {
			case Gl.GL_DEBUG_SOURCE_API -> "api";
			case Gl.GL_DEBUG_SOURCE_WINDOW_SYSTEM -> "window system";
			case Gl.GL_DEBUG_SOURCE_SHADER_COMPILER -> "shader compiler";
			case Gl.GL_DEBUG_SOURCE_THIRD_PARTY -> "third party";
			case Gl.GL_DEBUG_SOURCE_APPLICATION -> "application";
			case Gl.GL_DEBUG_SOURCE_OTHER -> "other";
			default -> "source 0x" + Integer.toHexString(source);
		};
	}

	/**
	 * The name of a type of a message.
	 * @param type {@code GL_DEBUG_TYPE_*}
	 * @return its name
	 */
	static String typeName(final int type) {
		return switch (type) {
			case Gl.GL_DEBUG_TYPE_ERROR -> "error";
			case Gl.GL_DEBUG_TYPE_DEPRECATED_BEHAVIOR -> "deprecated";
			case Gl.GL_DEBUG_TYPE_UNDEFINED_BEHAVIOR -> "undefined behavior";
			case Gl.GL_DEBUG_TYPE_PORTABILITY -> "portability";
			case Gl.GL_DEBUG_TYPE_PERFORMANCE -> "performance";
			case Gl.GL_DEBUG_TYPE_MARKER -> "marker";
			case Gl.GL_DEBUG_TYPE_PUSH_GROUP -> "push group";
			case Gl.GL_DEBUG_TYPE_POP_GROUP -> "pop group";
			case Gl.GL_DEBUG_TYPE_OTHER -> "other";
			default -> "type 0x" + Integer.toHexString(type);
		};
	}

	/**
	 * Messages of high severity received (what a driver gives an error).
	 * @return their number
	 */
	public int highCount() {
		return this.high.get();
	}

	/**
	 * Messages of medium severity received (undefined behavior, dangerous constructs, performance problems).
	 * @return their number
	 */
	public int mediumCount() {
		return this.medium.get();
	}

	/**
	 * Messages of low severity received.
	 * @return their number
	 */
	public int lowCount() {
		return this.low.get();
	}

	/**
	 * Notifications received (the drivers say there which memory a buffer lives in, and the like: many of them, harmless).
	 * @return their number
	 */
	public int notificationCount() {
		return this.notifications.get();
	}

	/**
	 * Messages of type error received, whatever their severity.
	 * @return their number
	 */
	public int errorCount() {
		return this.errors.get();
	}

	/**
	 * The last 1024 messages of severity high, medium and low, each prefixed by its severity ("HIGH ", "MEDIUM ", "LOW "): beyond that the
	 * oldest are dropped, so a position in this list is not stable; count with {@link #highCount} and the others, which only grow.
	 * @return a copy, the oldest first
	 */
	public List<String> problems() {
		synchronized (this.problems) {
			return List.copyOf(this.problems);
		}
	}

	/**
	 * The last 64 notifications.
	 * @return a copy, the oldest first
	 */
	public List<String> notes() {
		synchronized (this.problems) {
			return List.copyOf(this.notes);
		}
	}

	/**
	 * A line for the journal and the checks: the counts per severity.
	 * @return for example {@code OpenGL debug output: 0 high, 0 medium, 2 low, 14 notifications, 0 errors}
	 */
	public String summary() {
		return "OpenGL debug output: " + this.high.get() + " high, " + this.medium.get() + " medium, " + this.low.get() + " low, " + this.notifications.get()
				+ " notifications, " + this.errors.get() + " errors";
	}
}
