#!/usr/bin/env bash
# What the start of the Vulkan backend costs to the thread of the window (VkStartBench, test sources), in turn cold (everything on
# that thread) and ahead (Gale.prepare and RenderDevice.prepare: the native functions linked and the pipelines compiled by
# other threads), a new Java each time. On lavapipe only, as tools/vk-device-check.sh: the figures of the driver are its own.
# Needs a build of the module with its test classes and the shaders of the checks: run tools/vk-device-check.sh once before.
#   vk-start-bench.sh [RUNS]   how many times each (default 3)
set -u
cd "$(dirname "$0")/.." || exit 2
. tools/classpath.sh
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
SHADERS=${OUTDIR:-target/vk-device-check}/shaders
[ -d "$SHADERS" ] || { echo "vk-start-bench: $SHADERS is missing: run tools/vk-device-check.sh once" >&2; exit 2; }
LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
[ -f "$LAVAPIPE" ] || { echo "vk-start-bench: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
gale_has_test_class org.atriasoft.gale.render.vk.VkStartBench || { echo "vk-start-bench: build the test classes first (mvn -o test-compile)" >&2; exit 2; }
gale_classpath gale-vk vk-start-bench
unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE
export VK_DRIVER_FILES="$LAVAPIPE"
export VK_LOADER_LAYERS_DISABLE='~implicit~'
for ((RUN = 1; RUN <= ${1:-3}; RUN++)); do
	for MODE in cold ahead; do
		echo "=== $MODE $RUN"
		"$JAVA_HOME/bin/java" -Xmx256m -Dgale.debug=false -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off --enable-native-access=ALL-UNNAMED \
			-cp "$SHADERS:$CP" org.atriasoft.gale.render.vk.VkStartBench "$MODE" || exit 1
	done
done
