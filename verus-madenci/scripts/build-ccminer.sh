#!/usr/bin/env bash
# =============================================================================
#  ccminer (VerusHash 2.2, ARM fork) -> Android arm64-v8a çapraz derleme
#
#  Çıktı: android/app/src/main/jniLibs/arm64-v8a/libccminer.so
#         (aslında bir PIE çalıştırılabilir dosyadır; Android 10+ yalnızca
#          nativeLibraryDir içindeki dosyaların çalıştırılmasına izin verdiği
#          için "lib*.so" adıyla paketlenir.)
#
#  Gereksinimler (Linux veya macOS):
#    - Android NDK r26+ (ANDROID_NDK_HOME veya ANDROID_NDK_ROOT ayarlı olmalı)
#    - git, curl, make, perl, autoconf, automake, libtool, pkg-config, file
#      Debian/Ubuntu: sudo apt install git curl make perl autoconf automake libtool libtool-bin pkg-config file
#
#  Kullanım:
#    export ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/27.2.12479018
#    ./scripts/build-ccminer.sh
#
#  Ayarlanabilir değişkenler:
#    MINER_REPO   (varsayılan: https://github.com/monkins1010/ccminer.git)
#    MINER_REF    (varsayılan: ARM  -> Verus 2.2 ARM dalı)
#    API          (varsayılan: 26   -> uygulamanın minSdk değeri)
#    JOBS         (varsayılan: çekirdek sayısı)
#    OPENSSL_VERSION, CURL_VERSION
#
#  ccminer GPL-3.0 lisanslıdır. Bu binary'yi dağıtırsanız kaynak kodunu (ve bu
#  betikle yaptığınız değişiklikleri) da sunmanız gerekir. Bkz. LICENSE, README.
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="${WORK:-$ROOT/build/ccminer-android}"
PREFIX="$WORK/sysroot"
OUT_DIR="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
OUT="$OUT_DIR/libccminer.so"

MINER_REPO="${MINER_REPO:-https://github.com/monkins1010/ccminer.git}"
MINER_REF="${MINER_REF:-ARM}"
API="${API:-26}"
OPENSSL_VERSION="${OPENSSL_VERSION:-3.0.15}"
CURL_VERSION="${CURL_VERSION:-8.11.1}"
JOBS="${JOBS:-$( (nproc || sysctl -n hw.ncpu) 2>/dev/null || echo 4)}"

log() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
die() { printf '\n\033[1;31mHATA: %s\033[0m\n' "$*" >&2; exit 1; }

# ----------------------------------------------------------------------------- NDK
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
[ -n "$NDK" ] && [ -d "$NDK" ] || die "ANDROID_NDK_HOME ayarlı değil. Android Studio > SDK Manager > SDK Tools > NDK kurun ve yolu verin."

case "$(uname -s)" in
  Linux)  HOST_TAG=linux-x86_64 ;;
  Darwin) HOST_TAG=darwin-x86_64 ;;   # NDK, Apple Silicon'da da bu dizini kullanır
  *) die "Desteklenmeyen işletim sistemi: $(uname -s) (Windows'ta WSL2 kullanın)" ;;
esac
TC="$NDK/toolchains/llvm/prebuilt/$HOST_TAG"
[ -x "$TC/bin/clang" ] || die "NDK araç zinciri bulunamadı: $TC"

TARGET=aarch64-linux-android
export ANDROID_NDK_ROOT="$NDK" ANDROID_NDK_HOME="$NDK"
export PATH="$TC/bin:$PATH"
export CC="$TC/bin/${TARGET}${API}-clang"
export CXX="$TC/bin/${TARGET}${API}-clang++"
export AR="$TC/bin/llvm-ar"
export RANLIB="$TC/bin/llvm-ranlib"
export STRIP="$TC/bin/llvm-strip"
export NM="$TC/bin/llvm-nm"
[ -x "$CC" ] || die "Derleyici yok: $CC (API=$API bu NDK'da destekleniyor mu?)"

for t in git curl make perl autoreconf libtoolize file; do
  command -v "$t" >/dev/null 2>&1 || command -v "g$t" >/dev/null 2>&1 || die "'$t' kurulu değil."
done

mkdir -p "$WORK/src" "$PREFIX/include" "$PREFIX/lib" "$OUT_DIR"
cd "$WORK/src"

fetch() { # url dosya
  [ -f "$2" ] || { log "İndiriliyor: $1"; curl -fL --retry 3 -o "$2.part" "$1" && mv "$2.part" "$2"; }
}

# ----------------------------------------------------------------------------- OpenSSL (statik)
if [ ! -f "$PREFIX/lib/libcrypto.a" ]; then
  fetch "https://github.com/openssl/openssl/releases/download/openssl-${OPENSSL_VERSION}/openssl-${OPENSSL_VERSION}.tar.gz" "openssl-${OPENSSL_VERSION}.tar.gz"
  rm -rf "openssl-${OPENSSL_VERSION}"; tar xzf "openssl-${OPENSSL_VERSION}.tar.gz"
  log "OpenSSL ${OPENSSL_VERSION} derleniyor (android-arm64, statik)"
  (
    cd "openssl-${OPENSSL_VERSION}"
    # OpenSSL kendi derleyici adını seçer; CC'yi boşaltıyoruz.
    env -u CC -u CXX ./Configure android-arm64 -D__ANDROID_API__="$API" \
      no-shared no-tests no-ui-console no-engine --prefix="$PREFIX" --openssldir="$PREFIX/ssl" --libdir=lib
    make -j"$JOBS" build_libs
    make install_dev
  )
fi

# ----------------------------------------------------------------------------- libcurl (statik)
if [ ! -f "$PREFIX/lib/libcurl.a" ]; then
  fetch "https://curl.se/download/curl-${CURL_VERSION}.tar.xz" "curl-${CURL_VERSION}.tar.xz"
  rm -rf "curl-${CURL_VERSION}"; tar xJf "curl-${CURL_VERSION}.tar.xz"
  log "libcurl ${CURL_VERSION} derleniyor (statik, yalnızca gerekli özellikler)"
  (
    cd "curl-${CURL_VERSION}"
    ./configure --host="$TARGET" --prefix="$PREFIX" \
      --with-openssl="$PREFIX" --with-zlib \
      --disable-shared --enable-static --disable-manual --disable-docs \
      --disable-ldap --disable-ldaps --disable-rtsp --disable-dict --disable-telnet \
      --disable-tftp --disable-pop3 --disable-imap --disable-smtp --disable-gopher \
      --disable-mqtt --disable-smb --disable-ntlm \
      --without-libpsl --without-brotli --without-zstd --without-nghttp2 \
      --without-libidn2 --without-librtmp --without-libssh2
    make -j"$JOBS"
    make install
  )
fi

# Bionic'te pthread ve rt libc'nin içindedir; ccminer'ın configure betiği -lpthread / -lrt
# aradığı için boş arşivler koyuyoruz (linker'ın bunları bulup hata vermemesi için).
for l in pthread rt; do
  [ -f "$PREFIX/lib/lib$l.a" ] || "$AR" rcs "$PREFIX/lib/lib$l.a"
done

# ----------------------------------------------------------------------------- ccminer kaynağı
if [ ! -d ccminer/.git ]; then
  log "ccminer kaynağı alınıyor: $MINER_REPO ($MINER_REF)"
  git clone --depth 1 --branch "$MINER_REF" "$MINER_REPO" ccminer
fi
cd ccminer
git rev-parse HEAD > "$WORK/ccminer-commit.txt"
log "ccminer commit: $(cat "$WORK/ccminer-commit.txt")"

# Proje içindeki isteğe bağlı yamalar (Android/bionic uyumluluğu vb.)
if compgen -G "$ROOT/scripts/patches/*.patch" >/dev/null; then
  for p in "$ROOT"/scripts/patches/*.patch; do
    if git apply --check "$p" 2>/dev/null; then log "Yama uygulanıyor: $(basename "$p")"; git apply "$p"; fi
  done
fi

# ----------------------------------------------------------------------------- ccminer derleme
log "ccminer derleniyor (arm64-v8a, armv8-a+crypto, API $API)"
make distclean >/dev/null 2>&1 || true
# ccminer'ın configure.ac dosyası libcurl'ün LIBCURL_CHECK_CONFIG makrosunu kullanır; bu makro
# libcurl.m4 içindedir. Derlediğimiz curl'ün kurduğu kopyayı aclocal'a gösteriyoruz.
CURL_M4_DIR=""
for d in "$PREFIX/share/aclocal" "$WORK/src/curl-${CURL_VERSION}/docs/libcurl"; do
  [ -f "$d/libcurl.m4" ] && { CURL_M4_DIR="$d"; break; }
done
[ -n "$CURL_M4_DIR" ] || die "libcurl.m4 bulunamadı (curl derlemesi eksik)."
export ACLOCAL_PATH="$CURL_M4_DIR${ACLOCAL_PATH:+:$ACLOCAL_PATH}"
export PATH="$PREFIX/bin:$PATH"   # curl-config
./autogen.sh

ARCH_FLAGS="-march=armv8-a+crypto -mtune=cortex-a76"
COMMON_FLAGS="-O3 -fPIE -fPIC $ARCH_FLAGS -I$PREFIX/include -D__ANDROID_API__=$API -Wno-error"

./configure --host="$TARGET" \
  --with-libcurl="$PREFIX" \
  CC="$CC" CXX="$CXX" AR="$AR" RANLIB="$RANLIB" \
  CFLAGS="$COMMON_FLAGS" \
  CXXFLAGS="$COMMON_FLAGS -std=gnu++14" \
  CPPFLAGS="-I$PREFIX/include" \
  LDFLAGS="-L$PREFIX/lib -pie -static-libstdc++ -fopenmp -static-openmp" \
  LIBS="-lcurl -lssl -lcrypto -lz -lm -ldl"

make -j"$JOBS"

BIN="$(find . -maxdepth 1 -type f -name ccminer -perm -u+x | head -n1)"
[ -n "$BIN" ] || die "ccminer çıktısı bulunamadı."

"$STRIP" --strip-unneeded "$BIN"
cp "$BIN" "$OUT"
chmod 755 "$OUT"

# ----------------------------------------------------------------------------- doğrulama
log "Doğrulama"
file "$OUT"
file "$OUT" | grep -q "ARM aarch64" || die "Çıktı aarch64 değil!"
file "$OUT" | grep -Eqi "pie executable|shared object" || die "Çıktı PIE değil (Android PIE olmayan dosyaları çalıştırmaz)."
if "$TC/bin/llvm-readelf" -d "$OUT" | grep -q 'NEEDED.*libc++_shared'; then
  die "libc++_shared.so bağımlılığı var; -static-libstdc++ uygulanmamış."
fi
"$TC/bin/llvm-readelf" -d "$OUT" | grep NEEDED || true
# Yalnızca Android'in sistemde sağladığı kütüphanelere bağımlı olabilir (libomp.so, libc++_shared.so vb. yok).
SYSTEM_LIBS="libc.so libm.so libdl.so liblog.so libz.so"
for lib in $("$TC/bin/llvm-readelf" -d "$OUT" | sed -n 's/.*Shared library: \[\(.*\)\]/\1/p'); do
  case " $SYSTEM_LIBS " in *" $lib "*) ;; *) die "Android'de bulunmayan kütüphaneye bağımlılık: $lib" ;; esac
done

cp "$WORK/ccminer-commit.txt" "$ROOT/ccminer-commit.txt"
log "Tamam: $OUT ($(du -h "$OUT" | cut -f1))"
echo "Kaynak commit: $(cat "$WORK/ccminer-commit.txt")  — GPL gereği bu commit'i README/sürüm notlarında belirtin."
