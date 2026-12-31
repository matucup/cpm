#!/usr/bin/env bash
# Mengambil file .mpp asli dari repositori publik untuk MppCorpusTest.
# File tidak disimpan di repo ini karena hak ciptanya milik pembuat masing-masing.
#
# Pemakaian: scripts/ambil-korpus.sh <folder>
#            MPP_CORPUS=<folder> mvn test
set -euo pipefail

tujuan="${1:?Sebutkan folder tujuan}"

# Commit dikunci supaya hasil uji tidak berubah ketika repositori sumbernya diperbarui.
ambil() { # nama, repositori, commit, folder
  local folder="$tujuan/$1"
  if [ -f "$folder/.lengkap" ] && [ "$(cat "$folder/.lengkap")" = "$3" ]; then
    echo "$1 sudah ada"
    return
  fi
  rm -rf "$folder"
  git init --quiet "$folder"
  git -C "$folder" remote add origin "https://github.com/$2"
  git -C "$folder" config core.sparseCheckout true
  echo "/$4/" > "$folder/.git/info/sparse-checkout"
  git -C "$folder" fetch --quiet --depth 1 --filter=blob:none origin "$3"
  GIT_LFS_SKIP_SMUDGE=1 git -C "$folder" checkout --quiet FETCH_HEAD
  echo "$3" > "$folder/.lengkap"
  echo "$1: $(find "$folder" -iname '*.mpp' | wc -l) file .mpp"
}

mkdir -p "$tujuan"
ambil mpxj joniles/mpxj 92faa9a8697b1e47f92c7e1cb59920b776b74266 junit/data
ambil aspose-net aspose-tasks/Aspose.Tasks-for-.NET 890b88eadd44833bd94cf72d44bb58d526a2cef4 Examples/Data
ambil aspose-java aspose-tasks/Aspose.Tasks-for-Java df22cc637887f5cc48dbaf97450a1b1614477477 Examples/src/main/resources
