#!/bin/sh
# Probe for Path.toUri: every byte in two single-byte locales, then directories the JVM can and
# cannot see. Run from the repository root, as an ordinary user. Makes its locale and files in a
# temporary folder.
set -eu
probe=$(pwd)/tests/probes/UnixPathToUri.java
top=$(mktemp -d)
mkdir "$top/loc" "$top/classes" "$top/run"
cp -r /usr/lib/locale/C.utf8 "$top/loc/C.utf8"
localedef -i en_US -f ISO-8859-15 "$top/loc/en_US.iso885915"
localedef -i en_US -f ISO-8859-1 "$top/loc/en_US.iso88591"
export LOCPATH="$top/loc"
javac -d "$top/classes" "$probe"
java="java -cp $top/classes"
for locale in en_US.iso885915 en_US.iso88591; do
    echo "## bytes, $locale"
    LC_ALL=$locale $java UnixPathToUri bytes
done
export LC_ALL=C.UTF-8
cd "$top/run"
mkdir folder locked locked/inner
: > plain
ln -s folder link-to-folder
ln -s nowhere dangling
chmod 000 locked
long=/tmp$(printf '/abcdefgh%.0s' $(seq 600))
echo "## names"
$java UnixPathToUri names "" . .. / // folder folder/. folder//x/.. plain plain/x missing \
    link-to-folder dangling locked locked/inner "$long" | sed "s|$top|\$TOP|g"
chmod 755 locked
echo "## the working folder's parent may no longer be searched"
mkdir -p p/q/sub
(cd p/q && chmod 000 "$top/run/p" && $java UnixPathToUri names sub . | sed "s|$top|\$TOP|g")
chmod 755 p
echo "## -Duser.dir names another folder"
mkdir here there there/x there/y here/z
: > here/x
: > there/z
(cd here && $java -Duser.dir="$top/run/there" UnixPathToUri names x y z | sed "s|$top|\$TOP|g")
rm -rf "$top"
