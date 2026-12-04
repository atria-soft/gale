#!/usr/bin/env bash
# The Vulkan device check (doc/RENDER_VULKAN.md section 9): VkDeviceSmoke (test sources) makes an instance, chooses the
# device, prints its capabilities, makes a raw VulkanDevice, clears a 64x64 RGBA8 image by vkCmdBeginRendering, copies it
# to a host buffer and compares the bytes; it requires 0 validation message, then checks that the layer reports a missing
# barrier (a control). Then (lot R6.2, VkRenderDeviceChecks) a VkRenderDevice: capabilities, buffers and textures uploaded
# and read back to the byte, depth targets cleared and read back, 1000 objects made and destroyed with the allocator back to
# 0, the closed device, 0 validation message. Then (lot R6.3, VkFrameChecks) the frames: five on the timeline, the destruction
# at n + 2, the frame ring that grows, the window cleared and captured to the byte, uploads inside a frame read back, the
# order of the captures, abandon from another thread then close. Then (lot R6.4, VkPipelineChecks) the programs and
# pipelines: litShadow and the native twins of apicheck (built here into $OUT/shaders, so glslc and spirv-cross are needed)
# loaded, their layouts interned, their VkPipelines made in two pass layouts, a legacy program refused, the pipelines of a
# program destroyed with it, the disk cache written, read back by a second device, written every 64 pipelines, off when asked
# (every run is under -Dgale.vk.pipelineCache=off; the cache checks give their devices a temporary folder). Then (lot R6.5,
# VkPassChecks) the passes: the same draws in an off-screen target and in the window read back to the byte (Y, winding,
# viewport, scissor, cleared rectangle, indices), the descriptor sets (variants that follow the frame ring when it grows, the
# Draw block alone, a durable set), textures made, attached and destroyed in one frame, and, without debug, the cost of a draw
# with the vkCmd* functions critical then normal. Then an
# application that clears its window through Gale.run, headless, -Dgale.backend=vulkan (VkClearRun): its last frame captured
# to the byte before onDestroy, 0 validation message. Needs a build of the module with its test classes
# (mvn -o test-compile). Run it under `lourd -c`.
#
# Never on a real GPU (V6): only lavapipe is loaded (VK_DRIVER_FILES: the NVIDIA driver is not even opened), the implicit
# layers are off (NVIDIA ships some), the device asked for is a CPU one, and the check refuses any other unless
# GALE_VK_ALLOW_GPU=1. No X server: no window, no surface. Runs twice: with -Dgale.debug=true (validation layer with its
# synchronization validation, messenger, names), then without (no layer, the vkCmd* functions linked as critical).
# The shader tools are found on the PATH, or given as the gale build takes them: the arguments -Dgale.glslc=PATH and
# -Dgale.spirvcross=PATH, or the environment GALE_GLSLC and GALE_SPIRVCROSS.
# Exit status 0 when all passed, 1 when one failed, 2 for a missing package.
set -u
cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
TOOLS=()
[ -z "${GALE_GLSLC:-}" ] || TOOLS+=("-Dgale.glslc=$GALE_GLSLC")
[ -z "${GALE_SPIRVCROSS:-}" ] || TOOLS+=("-Dgale.spirvcross=$GALE_SPIRVCROSS")
for ARG in "$@"; do
	case "$ARG" in
		-Dgale.glslc=*|-Dgale.spirvcross=*) TOOLS+=("$ARG") ;;
		*) echo "vk-device-check: unknown argument $ARG (only -Dgale.glslc=PATH and -Dgale.spirvcross=PATH)" >&2; exit 2 ;;
	esac
done
ldconfig -p 2> /dev/null | grep -q 'libvulkan\.so\.1' || [ -e /usr/lib/libvulkan.so.1 ] || [ -e /usr/lib64/libvulkan.so.1 ] \
	|| { echo "vk-device-check: libvulkan.so.1 is missing (package vulkan-icd-loader)" >&2; exit 2; }
LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
[ -f "$LAVAPIPE" ] || { echo "vk-device-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
[ -f /usr/share/vulkan/explicit_layer.d/VkLayer_khronos_validation.json ] \
	|| { echo "vk-device-check: the validation layer is missing (package vulkan-validation-layers)" >&2; exit 2; }
[ -d target/test-classes/org/atriasoft/gale/render/vk ] || { echo "vk-device-check: build the test classes first (mvn -o test-compile)" >&2; exit 2; }
OUT=${OUTDIR:-target/vk-device-check}
mkdir -p "$OUT"
if [ ! -f target/cp-test.txt ] || [ pom.xml -nt target/cp-test.txt ]; then
	MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt -Dmdep.includeScope=test \
		|| { echo "vk-device-check: the classpath could not be written" >&2; exit 2; }
fi
# The native shaders of the checks live in the test resources, so the build of the module did not make their outputs: build
# them here, as gl-device-check.sh does.
rm -rf "$OUT/shaders"
"$JAVA_HOME/bin/java" -Xmx256m ${TOOLS[@]+"${TOOLS[@]}"} \
	-cp "target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.shader.ShaderBuild \
	--sources src/test/resources --out "$OUT/shaders" --work "$OUT/shader-work" > "$OUT/shader-build.log" 2>&1 \
	|| { cat "$OUT/shader-build.log"; echo "vk-device-check: the native shaders could not be built (needs glslc and spirv-cross)" >&2; exit 2; }
unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE
export VK_DRIVER_FILES="$LAVAPIPE"
export VK_LOADER_LAYERS_DISABLE='~implicit~'
export VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true
export LP_NUM_THREADS=${LP_NUM_THREADS:-4}
STATUS=0
# Twice: under debug (validation, messenger), then without (no layer, the vkCmd* functions linked as critical).
for DEBUG in true false; do
	echo "=== -Dgale.debug=$DEBUG"
	timeout -k 5 300 "$JAVA_HOME/bin/java" -Xmx256m -Dgale.debug=$DEBUG -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off --enable-native-access=ALL-UNNAMED \
		-cp "$OUT/shaders:target/test-classes:target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.vk.VkDeviceSmoke > "$OUT/debug-$DEBUG.log" 2>&1
	RUN=$?
	cat "$OUT/debug-$DEBUG.log"
	[ "$RUN" -eq 0 ] || STATUS=1
	echo "=== Gale.run headless, -Dgale.backend=vulkan, -Dgale.debug=$DEBUG"
	timeout -k 5 60 "$JAVA_HOME/bin/java" -Xmx256m -Dgale.debug=$DEBUG -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off -Dgale.backend=vulkan -Dgale.window=headless \
		--enable-native-access=ALL-UNNAMED -cp "target/test-classes:target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.vk.VkClearRun \
		> "$OUT/gale-run-$DEBUG.log" 2>&1
	RUN=$?
	cat "$OUT/gale-run-$DEBUG.log"
	[ "$RUN" -eq 0 ] || STATUS=1
done
exit "$STATUS"
