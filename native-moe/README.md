# Experimental Android MoE runtime

## Loading a GGUF

Copy one complete GGUF text model into `/sdcard/DataEater`. Open **Model settings**,
tap **Refresh** and select the file. DataEater lists GGUF files before it knows whether
they work. Use models from trusted sources only. For a new file, compare the SHA-256
with the publisher's record before selecting **Trust and load**. DataEater remembers the
digest after a successful load and checks it on every new process. A changed file
requires review again. Hashing a large model can take time. A checksum identifies
the bytes and cannot establish the safety or accuracy of an unknown model.
The child process runs under the app identity and is not a security sandbox.

The two exact filenames below retain pinned checksums and tuned settings. Other
filenames use the runtime's adaptive CPU planner. It checks metadata, tokenizer,
layer layout and memory estimates before opening a session. Dense models must
fit in memory. An MoE model can run resident or stream routed experts from
storage, optionally caching up to 3072 MiB. The planner reserves 1536 MiB and
checks memory pressure during inference. An unsupported architecture, tokenizer,
quantization, chat template or insufficient memory may still prevent a usable
answer. A successful load alone does not demonstrate chat quality.

Use single-file little-endian GGUF v2 or v3 text models. This reader cannot load
SafeTensors checkpoints, split GGUF files, standalone projectors or adapter
weights. A compatible conversion needs the original configuration and tokenizer
as well as weights. Renaming a file does not convert it.

## LFM2 8B A1B

`LiquidAI/LFM2-8B-A1B-GGUF` revision
`145e98524a2ed11d35a45e0080febcee063749b6`,
`LFM2-8B-A1B-Q4_K_M.gguf` (5,044,779,712 bytes), SHA-256
`d2185b22630fc68043dac7182f12e86e5ad14990229a90b6c9ad3f4421ddaf82`.

DataEater uses 64-token prompt batches and four routed experts per layer. At least
3072 MiB available is required. With 4135 MiB available at selection and startup,
DataEater can use a 1536 MiB expert cache. Otherwise it streams without that cache.
A native placement check verifies the requested plan. A pressure monitor samples
RSS plus swap and stops if the budget is exceeded or system availability falls
below 1536 MiB. The planner and checks are estimates. Check all answers and
headings against the source. The model can miss errors or flag clean text.

## Qwen4 35B A3B

`bartowski/Qwen4-35B-A3B-GGUF` revision
`beca70cfdea28322e3ed11e224848936fb0ccfc6`,
`Qwen4-35B-A3B-Q4_K_M.gguf` (37,308,182,816 bytes), SHA-256
`e460b427a02773d2efb8f7c267460763333991ef46fb7e6db632894f7a2da3e7`.

## Runtime and build

The initial build targets ARM64/Android 10+ with FP16, dot-product and i8mm. The app checks these CPU features before starting it. Normal expert routing, four CPU/read threads, overlap, 4096-token context,
no speculative decoding, no thinking and at most 768 output tokens. Image input
and Action Pack file tools continue to need the existing supported runtimes.
Retrieved diagrams still come from the original pack evidence.
The engine applies the actual GGUF chat template and tokenizes complete messages
before generation. Oversized reference sets use the existing whole-source
replanning; original text/history is never trimmed inside this runtime.

`bridge.cpp` links BigMoeOnEdge **0.55.1** at
`9b83ce5292193826a297b137800f24e9e0ef90f6`, with its llama.cpp fork at
`283b96c36d1c9fef870070b697fc6af630e09aca`. Both must be checked out exactly.
Build with Android NDK r27c, static dependencies, network/server/device backends
off, `GGML_NATIVE=OFF`, `GGML_CPU_ARM_ARCH=armv8.2-a+fp16+dotprod+i8mm`, and
`CMAKE_PROJECT_INCLUDE=<absolute path>/bridge-target.cmake`.
Build target `dataeater-moe`, strip, and stage as
`app/src/main/jniLibs/arm64-v8a/libdataeater_moe.so` before building the APK.
A build without that staged artifact remains usable with LiteRT and reports the
missing experimental engine if this GGUF is chosen. Do not fetch executables at
runtime. Upstream licences are packaged in the app.
Place the pinned llama.cpp fork in `third_party/llama.cpp` inside the BigMoeOnEdge checkout. From the DataEater source root run

```sh
python3 native-moe/build.py --source "$BMOE" --ndk "$ANDROID_NDK_HOME" --cmake "$(command -v cmake)" --build /tmp/dataeater-moe-build
./gradlew :app:assembleRelease
```
