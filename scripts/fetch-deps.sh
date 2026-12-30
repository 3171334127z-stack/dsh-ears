#!/usr/bin/env bash
set -euo pipefail
mkdir -p app/libs app/src/main/assets
if [ ! -f app/libs/sherpa-onnx-2.0.4.aar ]; then
  echo "Downloading official sherpa-onnx-2.0.4.aar..."
  curl -fsSL -o app/libs/sherpa-onnx-2.0.4.aar \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar"
fi
if [ ! -f app/src/main/assets/silero_vad.onnx ]; then
  echo "Downloading official silero_vad.onnx..."
  curl -fsSL -o app/src/main/assets/silero_vad.onnx \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
fi
echo "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6  app/src/main/assets/silero_vad.onnx" | sha256sum -c -
ls -lh app/libs/sherpa-onnx-2.0.4.aar app/src/main/assets/silero_vad.onnx
