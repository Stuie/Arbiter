#!/bin/sh
# Starts Arbiter with the Java runtime that ships beside it in this bundle (decision 0106).
# The bundle build copies this file to bin/arbiter.

# Package managers put a symbolic link to bin/arbiter on the PATH: follow links to find the bundle.
self=$0
while [ -h "$self" ]; do
    link=$(readlink "$self")
    case $link in
        /*) self=$link ;;
        *) self=$(dirname "$self")/$link ;;
    esac
done
home=$(cd "$(dirname "$self")/.." && pwd -P) || exit 1

exec "$home/runtime/bin/java" -jar "$home/lib/arbiter.jar" "$@"
