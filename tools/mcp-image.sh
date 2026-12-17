#!/bin/sh
# Builds reglet-mcp as a self-contained runtime image (jlink): target/reglet-mcp/bin/reglet-mcp needs no installed Java.
#   tools/mcp-image.sh            -> reglet-mcp/target/reglet-mcp
#   reglet-mcp/target/reglet-mcp/bin/reglet-mcp --root <folder>
set -eu
cd "$(dirname "$0")/.."
mvn -q package -DskipTests -pl reglet-mcp -am
modules=""
for module in reglet-core reglet-fonts reglet-xlsx reglet-ods reglet-html reglet-markdown reglet-rtf reglet-doc reglet-docx reglet-odt reglet-pdf reglet-imaging reglet-css reglet-validation reglet reglet-mcp; do
  modules="$modules${modules:+:}$module/target/classes"
done
rm -rf reglet-mcp/target/reglet-mcp
jlink --module-path "$modules" --add-modules com.maganati.reglet.mcp \
  --launcher reglet-mcp=com.maganati.reglet.mcp/com.maganati.reglet.mcp.McpServer \
  --strip-debug --no-header-files --no-man-pages --compress zip-6 \
  --output reglet-mcp/target/reglet-mcp
echo "reglet-mcp/target/reglet-mcp/bin/reglet-mcp"
