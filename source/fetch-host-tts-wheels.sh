#!/usr/bin/env bash
# Optional reproducible HOST ONLY (Linux x86-64, Python 3.12) voice matrix.
# No phone, account, user files or platform settings modified.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p host-tts-smoke
fetch(){
  local name="$1" url="$2" sha="$3"
  if [ ! -f "host-tts-smoke/$name" ];then
    curl -fLsS --max-time 60 "$url" -o "host-tts-smoke/$name.tmp"
    echo "$sha  host-tts-smoke/$name.tmp"|sha256sum -c -
    mv "host-tts-smoke/$name.tmp" "host-tts-smoke/$name"
  fi
  echo "$sha  host-tts-smoke/$name"|sha256sum -c -
}
fetch sherpa_onnx-2.0.4-cp312-cp312-manylinux2014_x86_64.manylinux_2_17_x86_64.whl https://files.pythonhosted.org/packages/43/73/eb35466015d61ef29a1e6f5c10fdc7ebf151108101e58e9082a5243d8f2c/sherpa_onnx-2.0.4-cp312-cp312-manylinux2014_x86_64.manylinux_2_17_x86_64.whl 7b36dccf08068325026bd5424213c531620a2439b0e3486d8846e21a024d7210
fetch sherpa_onnx_core-2.0.4-py3-none-manylinux2014_x86_64.whl https://files.pythonhosted.org/packages/eb/49/72fc824414b42d3f0729f9b6ed7f43c1c506b085b0f927f6217ebcbe6c02/sherpa_onnx_core-2.0.4-py3-none-manylinux2014_x86_64.whl 085a997fd0d12f1b0dcc98c72dfeed8127be31d88399fb28122c524cb4585698
python3 -m pip install --no-deps --no-index --target host-tts-smoke/combined host-tts-smoke/sherpa_onnx-2.0.4*.whl host-tts-smoke/sherpa_onnx_core-2.0.4*.whl
echo 'With the model restored and NumPy available:'
echo 'PYTHONPATH="$(realpath host-tts-smoke/combined)" python3 verify-bundled-voice-host.py'
