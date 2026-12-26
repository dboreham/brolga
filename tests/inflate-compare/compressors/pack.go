// Writes each file of /in with Go's compressors, raw, zlib and gzip, at four levels.
package main

import (
	"bytes"
	"compress/flate"
	"compress/gzip"
	"compress/zlib"
	"fmt"
	"io"
	"os"
	"path/filepath"
)

func main() {
	files, err := os.ReadDir("/in")
	check(err)
	for _, level := range []int{flate.HuffmanOnly, 1, 6, 9} {
		for _, kind := range []string{"nowrap", "zlib", "gzip"} {
			dir := fmt.Sprintf("/out/go_%d.%s", level, kind)
			check(os.MkdirAll(dir, 0o777))
			for _, file := range files {
				data, err := os.ReadFile(filepath.Join("/in", file.Name()))
				check(err)
				var out bytes.Buffer
				var w io.WriteCloser
				switch kind {
				case "nowrap":
					w, err = flate.NewWriter(&out, level)
				case "zlib":
					w, err = zlib.NewWriterLevel(&out, level)
				default:
					w, err = gzip.NewWriterLevel(&out, level)
				}
				check(err)
				// two writes and a flush between them, which adds an empty stored block
				_, err = w.Write(data[:len(data)/2])
				check(err)
				check(w.(interface{ Flush() error }).Flush())
				_, err = w.Write(data[len(data)/2:])
				check(err)
				check(w.Close())
				check(os.WriteFile(filepath.Join(dir, file.Name()), out.Bytes(), 0o666))
			}
		}
	}
}

func check(err error) {
	if err != nil {
		panic(err)
	}
}
