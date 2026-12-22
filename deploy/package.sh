#!/bin/sh
# Package only build outputs, never the repository or development secrets.
set -eu
cd "$(dirname "$0")"
set -- ../backend/target/agent-trust-*.jar
[ "$#" = 1 ] && [ -s "$1" ] && [ -s ../frontend/dist-demo/index.html ] || {
  echo "Build the backend and workbench first" >&2; exit 1;
}
umask 022
mkdir -p private
origin=${WORKBENCH_URL:-https://localhost:8443}
echo "$origin" | grep -Eq '^https://[a-z0-9.-]+(:[0-9]+)?$' || exit 2
[ "$(printf %s "$origin" | wc -l)" -eq 0 ] || exit 2
target=$(sh linux.sh "${DIST_ARCH:-$(uname -m)}")
stage=$(mktemp -d ./release.XXXXXXXX)
mkdir "$stage/bin"
for binary in agent merchant; do
  install -m 755 "../mock-agents/target/$target/release/$binary" "$stage/bin/$binary"
done
cp "$1" "$stage/app.jar"
cp -R ../frontend/dist-demo "$stage/workbench"
mkdir "$stage/site"
cp ../frontend/src/tokens.css ../frontend/public/mark.svg site/style.css site/_headers "$stage/site/"
cp -R ../frontend/public/fonts "$stage/site/"
sed "s|__WORKBENCH__|$origin|g" site/index.html > "$stage/site/index.html"
chmod 755 "$stage"
if [ -d release ]; then
  mv release "./private/previous-${stage#./release.}"
fi
mv "$stage" release
echo "Packaged deploy/release"
