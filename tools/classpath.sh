# Sourced (never run) by the tools of gale, from the root of the repository: the class path of the tests of one module.
#
# gale is a parent of four modules (doc/RENDER_R5.md): gale, gale-null, gale-vk, gale-gl. A tool runs the classes of the working
# tree, never the jars of ~/.m2: the test class path of a module is written by one Maven call in the reactor of gale
# (test-compile, then dependency:build-classpath), where every module of gale resolves to its target/classes and its test-jar
# to its target/test-classes. It is written again when it is missing or older than a pom. The test class path of gale-gl holds
# every module of gale, their test classes included; the one of gale-vk holds gale and gale-vk, and no LWJGL (none of the modules has any since S5.8): the checks of
# Vulkan alone (vk-device-check.sh, vk-swapchain-check.sh, sdl-input-check.sh) run on it.
#
#   gale_classpath MODULE NAME    sets CP to MODULE/target/test-classes, MODULE/target/classes and the test class path of
#                                 MODULE; NAME starts the error message, and the tool exits with 2 when Maven fails
#
# The local repository is the one of Maven (MAVEN_ARGS="-Dmaven.repo.local=..." chooses another).
gale_classpath() {
	local module=$1 name=$2
	local file=$module/target/cp-test.txt
	if [ ! -f "$file" ] || [ -n "$(find pom.xml gale/pom.xml gale-null/pom.xml gale-vk/pom.xml gale-gl/pom.xml -newer "$file" -print -quit)" ]; then
		MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt \
			-Dmdep.includeScope=test || { echo "$name: the classpath could not be written" >&2; exit 2; }
	fi
	CP="$module/target/test-classes:$module/target/classes:$(cat "$file")"
}

#   gale_has_test_class CLASS     true when a module of gale has compiled the test class CLASS (a dotted name)
gale_has_test_class() {
	local path module
	path=$(printf '%s' "$1" | tr . /).class
	for module in gale gale-null gale-vk gale-gl; do
		[ -f "$module/target/test-classes/$path" ] && return 0
	done
	return 1
}
