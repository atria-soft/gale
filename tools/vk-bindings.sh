#!/usr/bin/env bash
# Regenerates the Vulkan bindings, gale-vk/src/main/org/atriasoft/gale/render/vk/ffi (doc/RENDER_VULKAN.md section 1), from the
# registry of the vulkan-headers package and the committed list tools/vk-subset.txt. VkBindgen (test sources, JDK only) is
# compiled here with javac, so it runs even when the committed bindings do not compile. It computes the layout of every
# structure, compiles a C program on the Vulkan headers that prints what the compiler sees (sizes, alignments, offsets,
# constants), and writes nothing when one value differs. Run it after a change of the list or of VkBindgen, or to move to
# newer headers on purpose, then commit the output; VkBindingsFreshTest keeps them in step.
#   VK_REGISTRY  the registry (default /usr/share/vulkan/registry/vk.xml)
#   VK_INCLUDE   the folder that holds vulkan/vulkan.h (default /usr/include)
# Exit status 0 on success, 1 on a difference with the compiler, 2 for a missing tool.
set -u
# Absolute before the cd: a relative VK_REGISTRY or VK_INCLUDE is read from the folder the script is run in.
REGISTRY=$(realpath -m -- "${VK_REGISTRY:-/usr/share/vulkan/registry/vk.xml}")
INCLUDE=$(realpath -m -- "${VK_INCLUDE:-/usr/include}")
cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
[ -f "$REGISTRY" ] || { echo "vk-bindings: $REGISTRY is missing (package vulkan-headers)" >&2; exit 2; }
[ -f "$INCLUDE/vulkan/vulkan.h" ] || { echo "vk-bindings: $INCLUDE/vulkan/vulkan.h is missing (package vulkan-headers)" >&2; exit 2; }
command -v cc > /dev/null || { echo "vk-bindings: no C compiler (cc)" >&2; exit 2; }
WORK=target/vk-bindings
rm -rf "$WORK"
mkdir -p "$WORK/classes"
"$JAVA_HOME/bin/javac" -J-Xmx256m -encoding UTF-8 -d "$WORK/classes" \
	gale-vk/src/test/org/atriasoft/gale/render/vk/gen/VkRegistry.java gale-vk/src/test/org/atriasoft/gale/render/vk/gen/VkBindgen.java \
	|| { echo "vk-bindings: VkBindgen does not compile" >&2; exit 2; }
# From gale-vk: VkBindgen reads its own sources by a path relative to the module, as the tests do.
ROOT=$PWD
cd gale-vk || exit 2
"$JAVA_HOME/bin/java" -Xmx256m -cp "$ROOT/$WORK/classes" org.atriasoft.gale.render.vk.gen.VkBindgen \
	--registry "$REGISTRY" --subset ../tools/vk-subset.txt --include "$INCLUDE" --work "$ROOT/$WORK" \
	--out src/main/org/atriasoft/gale/render/vk/ffi
