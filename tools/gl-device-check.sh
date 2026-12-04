#!/usr/bin/env bash
# Makes a GlDevice on a real OpenGL context and one object of each kind (GlDeviceSmoke): in its own virtual X server
# (Xvfb) with the software OpenGL of Mesa (llvmpipe), like dementia/tools/reference-images.sh. Needs a build of the
# module with its test classes (mvn -o test-compile). The native sample shader (src/test/resources/.../sample/litShadow.*,
# not in gale's main jar) is built here, into $OUT/shaders, with glslc and spirv-cross. Prints PASS/FAIL per check;
# exit status 0 when all passed, 1 when one failed, 2 for a missing tool. Runs with -Dgale.glDebug=true: the creations
# check the OpenGL errors and label their objects, which a release run does not.
set -u
cd "$(dirname "$0")/.." || exit 2
command -v Xvfb > /dev/null || { echo "gl-device-check: Xvfb is not installed" >&2; exit 2; }
. ../.island/manifest/java-home.sh
OUT=${OUTDIR:-target/gl-device-check}
mkdir -p "$OUT"
if [ ! -f target/cp-test.txt ] || [ pom.xml -nt target/cp-test.txt ]; then
	MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt -Dmdep.includeScope=test \
		|| { echo "gl-device-check: the classpath could not be written" >&2; exit 2; }
fi
# The native sample shader lives in the test resources, so the build of the module did not make its outputs: build it here.
rm -rf "$OUT/shaders"
"$JAVA_HOME/bin/java" -Xmx256m \
	-cp "target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.shader.ShaderBuild \
	--sources src/test/resources --out "$OUT/shaders" --work "$OUT/shader-work" \
	|| { echo "gl-device-check: the sample shader could not be built (needs glslc and spirv-cross)" >&2; exit 2; }
DISPLAY_FILE=$(mktemp)
Xvfb -displayfd 3 -screen 0 "1280x720x24" -ac +extension GLX +render -noreset 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
XVFB_PID=$!
trap 'kill "$XVFB_PID" 2> /dev/null; rm -f "$DISPLAY_FILE"' EXIT
for _ in $(seq 50); do
	[ -s "$DISPLAY_FILE" ] && break
	sleep 0.1
done
[ -s "$DISPLAY_FILE" ] || { echo "gl-device-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
export DISPLAY=":$(cat "$DISPLAY_FILE")"
unset WAYLAND_DISPLAY
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4}
timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx512m -Dgale.glDebug=true --enable-native-access=ALL-UNNAMED \
	-cp "$OUT/shaders:target/test-classes:target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.gl.GlDeviceSmoke
