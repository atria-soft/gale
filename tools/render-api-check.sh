#!/usr/bin/env bash
# Draws the same grid of features through the facade and through the render API on the OpenGL device
# (test/apicheck/RenderApiCheck) and requires the two pictures to be equal to the pixel, twice: in its own virtual X server
# (Xvfb) with the software OpenGL of Mesa (llvmpipe), like gl-device-check.sh. Needs a build of the module with its test
# classes (mvn -o test-compile), glslc and spirv-cross (the native sample shader is built into $OUT/shaders). The pictures
# of each run go to $OUT/run1 and $OUT/run2 (facade.png, api.png, diff-*.png when they differ). Exit status 0 when all
# passed, 1 when a check failed or the two runs differ, 2 for a missing tool.
set -u
cd "$(dirname "$0")/.." || exit 2
command -v Xvfb > /dev/null || { echo "render-api-check: Xvfb is not installed" >&2; exit 2; }
. ../.island/manifest/java-home.sh
OUT=${OUTDIR:-target/render-api-check}
mkdir -p "$OUT"
if [ ! -f target/cp-test.txt ] || [ pom.xml -nt target/cp-test.txt ]; then
	MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt \
		-Dmdep.includeScope=test || { echo "render-api-check: the classpath could not be written" >&2; exit 2; }
fi
rm -rf "$OUT/shaders" "$OUT/run1" "$OUT/run2"
"$JAVA_HOME/bin/java" -Xmx256m \
	-cp "target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.shader.ShaderBuild \
	--sources src/test/resources --out "$OUT/shaders" --work "$OUT/shader-work" \
	|| { echo "render-api-check: the sample shader could not be built (needs glslc and spirv-cross)" >&2; exit 2; }
DISPLAY_FILE=$(mktemp)
Xvfb -displayfd 3 -screen 0 "1280x720x24" -ac +extension GLX +render -noreset 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
XVFB_PID=$!
trap 'kill "$XVFB_PID" 2> /dev/null; rm -f "$DISPLAY_FILE"' EXIT
for _ in $(seq 50); do
	[ -s "$DISPLAY_FILE" ] && break
	sleep 0.1
done
[ -s "$DISPLAY_FILE" ] || { echo "render-api-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
export DISPLAY=":$(cat "$DISPLAY_FILE")"
unset WAYLAND_DISPLAY
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4}
STATUS=0
for RUN in run1 run2; do
	echo "== $RUN"
	timeout -k 5 150 "$JAVA_HOME/bin/java" -Xmx512m --enable-native-access=ALL-UNNAMED \
		-cp "$OUT/shaders:target/test-classes:target/classes:$(cat target/cp-test.txt)" \
		org.atriasoft.gale.test.apicheck.RenderApiCheck "$OUT/$RUN" || STATUS=1
done
if [ -f "$OUT/run1/api.rgba" ] && [ -f "$OUT/run2/api.rgba" ] && cmp -s "$OUT/run1/api.rgba" "$OUT/run2/api.rgba"; then
	echo "PASS the two runs draw the same pixels"
else
	echo "FAIL the two runs differ (or one did not finish): $OUT/run1/api.rgba, $OUT/run2/api.rgba"
	STATUS=1
fi
[ "$STATUS" -eq 0 ] && echo "render-api-check: PASS" || echo "render-api-check: FAIL"
exit "$STATUS"
