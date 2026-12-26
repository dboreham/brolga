#!/bin/sh
# Inside the container. Compresses each file of /in with every compressor into
# /out/<compressor>_<level>.<nowrap|zlib|gzip>/<same name>.
set -eu
umask 0
for file in /in/*; do
    name=${file##*/}
    for kind in deflate zlib gzip; do
        out=$kind
        [ $kind = deflate ] && out=nowrap
        mkdir -p /out/zopfli_5.$out
        zopfli --i5 --$kind -c "$file" > /out/zopfli_5.$out/$name
    done
    for level in 1 6 12; do
        mkdir -p /out/libdeflate_$level.gzip
        libdeflate-gzip -$level -c < "$file" > /out/libdeflate_$level.gzip/$name
    done
    for level in 1 5 9; do
        mkdir -p /out/sevenzip_$level.gzip
        7z a -tgzip -mx=$level -bso0 -bsp0 /out/sevenzip_$level.gzip/$name "$file"
    done
done
gopack
dpkg-query -W -f '${Package} ${Version}\n' zopfli libdeflate-tools 7zip golang-go golang-1.24-go 2>/dev/null > /out/versions || true
