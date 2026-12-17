#!/bin/bash
# Download a few freely distributed legacy-OS install images into a media folder,
# for example the media datastore as mounted on an HVM host.
#
#   tools/fetch-free-media.sh /mnt/<datastore>/legacy
#
# Only official, freely distributed images are listed here. Check each project's
# licence and download page; URLs change over time. Commercial systems are never
# fetched: supply your own licensed media.
set -u
D="${1:?usage: $0 <target folder>}"
mkdir -p "$D" && cd "$D" || exit 1

get() {  # get <url> <file>
  if [ -s "$2" ]; then echo "have $2"; return; fi
  if curl -fL --retry 3 -o "$2.part" "$1"; then mv "$2.part" "$2" && echo "ok   $2 $(stat -c %s "$2") bytes"
  else rm -f "$2.part"; echo "FAIL $2 ($1)"; fi
}

get "https://sourceforge.net/projects/reactos/files/ReactOS/0.4.15/ReactOS-0.4.15-x86-iso.zip/download" ReactOS-0.4.15-x86-iso.zip
if [ -s ReactOS-0.4.15-x86-iso.zip ] && ! ls ReactOS-0.4.15*.iso >/dev/null 2>&1; then
  python3 -I -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall('.')" ReactOS-0.4.15-x86-iso.zip
fi
get "https://cdimage.debian.org/cdimage/archive/4.0_r9/i386/iso-cd/debian-40r9-i386-netinst.iso" debian-40r9-i386-netinst.iso
get "http://ftp-archive.freebsd.org/pub/FreeBSD-Archive/old-releases/i386/ISO-IMAGES/4.11/4.11-RELEASE-i386-miniinst.iso" FreeBSD-4.11-RELEASE-i386-miniinst.iso
get "https://mirrors.rit.edu/haiku/r1beta6/haiku-r1beta6-x86_64-anyboot.iso" haiku-r1beta6-x86_64-anyboot.iso
# FreeDOS: download FD14LGCY.iso from https://www.freedos.org/download/ (Legacy CD)
# OpenIndiana: pick the current Hipster text ISO from https://www.openindiana.org/downloads/
ls -l "$D"
