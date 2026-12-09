#!/bin/bash
# Regenerates doc/SHADER_LINT.md: what every legacy (not #version 450) shader of the checkout needs to become native.
# Reads the sibling modules of this one; compiles each shader with glslangValidator when it is installed.
set -euo pipefail
cd "$(dirname "$0")/.."
. ../.island/manifest/java-home.sh
if command -v lourd > /dev/null; then
	lourd mvn -q -o -pl gale compile exec:exec@shader-lint
else
	mvn -q -o -pl gale compile exec:exec@shader-lint
fi
echo "doc/SHADER_LINT.md written"
