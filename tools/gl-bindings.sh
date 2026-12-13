#!/usr/bin/env bash
# Regenerates the OpenGL bindings, gale-gl/src/main/org/atriasoft/gale/render/gl/ffi (doc/SDL_S5.md section 3.2), from GL/glcorearb.h
# (package libglvnd) and the committed list tools/gl-subset.txt. GlBindgen (test sources, JDK only) is compiled here with javac,
# so it runs even when the committed bindings do not compile. It compiles a C program on the header that checks every prototype it
# kept against the declaration (a _Static_assert on the function type), the size and class of every type, and every constant, and
# writes nothing when one differs. Run it after a change of the list or of GlBindgen, or to move to a newer header on purpose,
# then commit the output; GlBindingsFreshTest keeps them in step. It loads no OpenGL library and opens no window.
#   GL_INCLUDE  the folder that holds GL/glcorearb.h (default /usr/include)
# Exit status 0 on success, 1 on a difference with the compiler, 2 for a missing tool.
set -u
# Absolute before the cd: a relative GL_INCLUDE is read from the folder the script is run in.
INCLUDE=$(realpath -m -- "${GL_INCLUDE:-/usr/include}")
cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
[ -f "$INCLUDE/GL/glcorearb.h" ] || { echo "gl-bindings: $INCLUDE/GL/glcorearb.h is missing (package libglvnd)" >&2; exit 2; }
command -v cc > /dev/null || { echo "gl-bindings: no C compiler (cc)" >&2; exit 2; }
WORK=target/gl-bindings
rm -rf "$WORK"
mkdir -p "$WORK/classes"
"$JAVA_HOME/bin/javac" -J-Xmx256m -encoding UTF-8 -d "$WORK/classes" \
	gale-gl/src/test/org/atriasoft/gale/render/gl/gen/GlHeader.java gale-gl/src/test/org/atriasoft/gale/render/gl/gen/GlBindgen.java \
	|| { echo "gl-bindings: GlBindgen does not compile" >&2; exit 2; }
# From gale-gl: GlBindgen reads its own sources by a path relative to the module, as the tests do.
ROOT=$PWD
cd gale-gl || exit 2
"$JAVA_HOME/bin/java" -Xmx256m -cp "$ROOT/$WORK/classes" org.atriasoft.gale.render.gl.gen.GlBindgen \
	--subset ../tools/gl-subset.txt --include "$INCLUDE" --work "$ROOT/$WORK" \
	--out src/main/org/atriasoft/gale/render/gl/ffi
