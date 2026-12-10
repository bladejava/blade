#!/bin/sh
# Install Blade @BLADE_VERSION@ (macOS and Linux).
# Brings Blade and its bundled Java 27 runtime into ~/.blade and installs the `blade` launcher into ~/.local/bin.
# Usage: curl -fsSL https://bladejava.dev/install.sh | sh
set -eu

if [ -z "${HOME:-}" ]; then
  printf 'HOME is not set. Set HOME to your home directory and run again.\n' >&2
  exit 1
fi

install_dir=${BLADE_INSTALL_DIR:-$HOME/.local/bin}
mkdir -p "$install_dir"
target=$install_dir/blade
tmp=$install_dir/.blade.tmp.$$

cat <<'__BLADE_WRAPPER_EOF__' > "$tmp"
@BLADE_SCRIPT@
__BLADE_WRAPPER_EOF__

chmod +x "$tmp"
mv -f "$tmp" "$target"

"$target" --version

case ":${PATH:-}:" in
  *":$install_dir:"*)
    printf 'Installed blade @BLADE_VERSION@ to %s. Next: blade new studio && cd studio && ./blade run\n' "$target"
    ;;
  *)
    printf 'Installed blade @BLADE_VERSION@ to %s.\n' "$target"
    printf 'Add it to your PATH:\n  export PATH="%s:$PATH"\n' "$install_dir"
    printf 'Then run: blade new studio && cd studio && ./blade run\n'
    ;;
esac
