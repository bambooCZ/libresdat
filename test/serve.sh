#!/bin/sh
# Spustí testovací stránku na http://127.0.0.1:8765/ (jwebserver je součástí JDK 18+).
exec jwebserver -b 127.0.0.1 -p 8765 -d "$(dirname "$(readlink -f "$0")")"
