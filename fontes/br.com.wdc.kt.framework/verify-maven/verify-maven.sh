#!/usr/bin/env bash
# Before publishing: the modules as they would ship to Maven Central, used by a project that is not this one. The build
# uses the modules from their sources; this is the first place their published form is made, and used.
#
#   ./verify-maven.sh
#
# Publishes every target this machine builds into a new folder, and builds the project beside this script, with its
# tests, on what is there.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
fontes="$(cd "$here/../.." && pwd)"
repository="$(mktemp -d)"
trap 'rm -rf "$repository"' EXIT

cd "$fontes"
./gradlew publishToMavenLocal -Dmaven.repo.local="$repository"
# the folder is new: the one version in it is the one just published
framework="$(ls "$repository/io/github/mrcdom/wdc/kt/framework-rest" | grep -v '\.xml$')"
./gradlew -p "$here" clean build -Prepository="$repository" -Pframework="$framework"
echo "framework $framework: published, and used by another project"
