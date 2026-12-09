#!/bin/bash
# Regenerates the committed reflection fixtures of the shader chain tests from the sample shaders
# (gale/src/test/resources/resources/gale/data/sample/litShadow.*): the raw output of the real spirv-cross (what the reader
# parses) and the reflection file the build writes (what the reader must give back). Also the reflection files of the
# native twins of the render API check (data/apicheck/native/*, in .../shader/apicheck), which the null device of the
# headless test reads instead of the tools.
# Run after changing a sample or check shader, an include it uses, or the reflection format; then run the tests of
# org.atriasoft.gale.render.shader and commit the fixtures with the change.
# Needs glslc and spirv-cross, and a JDK with the project's maven setup (see the root CLAUDE.md).
set -euo pipefail
cd "$(dirname "$0")/.."
. tools/classpath.sh
. ../.island/manifest/java-home.sh
fixtures=gale/src/test/resources/org/atriasoft/gale/render/shader/sample
work=target/shader-fixtures
built=$work/out/resources/gale/data/sample
# the sample is a test resource, not part of the main jar: build it by hand into target/shader-fixtures
if command -v lourd > /dev/null; then lourd mvn -q -o compile -DskipTests; else MAVEN_OPTS="-Xmx2g" /usr/bin/mvn -q -o compile -DskipTests; fi
gale_classpath gale-gl refresh-shader-fixtures
rm -rf "$work"
"$JAVA_HOME/bin/java" -Xmx256m -cp "$CP" org.atriasoft.gale.render.shader.ShaderBuild \
	--sources gale/src/test/resources --out "$work/out" --work "$work/scratch"
mkdir -p "$fixtures"
for stage in vert frag; do
	spirv-cross "$built/litShadow.$stage.spv" --reflect --output "$fixtures/litShadow.$stage.spirv-cross.json"
	cp "$built/litShadow.$stage.refl.json" "$fixtures/litShadow.$stage.refl.json"
done
# the native twins of the render API check: only the reflection file the build writes
check_fixtures=gale/src/test/resources/org/atriasoft/gale/render/shader/apicheck
check_built=$work/out/resources/gale/data/apicheck/native
if ! ls "$check_built"/*.refl.json > /dev/null 2>&1; then
	echo "refresh-shader-fixtures: no *.refl.json in $check_built, the build of the native twins produced nothing; fixtures left untouched" >&2
	exit 1
fi
rm -rf "$check_fixtures"
mkdir -p "$check_fixtures"
cp "$check_built"/*.refl.json "$check_fixtures/"
echo "fixtures refreshed in $fixtures and $check_fixtures"
