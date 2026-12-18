#!/usr/bin/env python3
"""Build an optional native executable from supplied pinned source (no downloads)."""
import argparse, hashlib, json, shutil, subprocess
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--source',type=Path,required=True);p.add_argument('--ndk',type=Path,required=True);p.add_argument('--cmake',type=Path,required=True);p.add_argument('--build',type=Path,required=True)
a=p.parse_args();here=Path(__file__).resolve().parent;source=a.source.resolve();build=a.build.resolve()
assert 'VERSION 0.55.1' in (source/'CMakeLists.txt').read_text(), 'Use the documented pinned source'
assert (source/'third_party/llama.cpp/ggml/src/ggml-cpu/ggml-cpu.c').is_file()
cmd=[str(a.cmake),'-S',str(source),'-B',str(build),f'-DCMAKE_TOOLCHAIN_FILE={a.ndk.resolve()}/build/cmake/android.toolchain.cmake','-DANDROID_ABI=arm64-v8a','-DANDROID_PLATFORM=android-29','-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON','-DCMAKE_BUILD_TYPE=Release',f'-DCMAKE_PROJECT_INCLUDE={here}/bridge-target.cmake','-DBMOE_BUILD_TESTS=ON','-DBMOE_BUILD_SERVER=OFF','-DBMOE_BUILD_DESKTOP=OFF','-DBMOE_BACKEND_MODULES=OFF','-DBUILD_SHARED_LIBS=OFF','-DGGML_NATIVE=OFF','-DGGML_OPENMP=OFF','-DGGML_OPENCL=OFF','-DGGML_VULKAN=OFF','-DLLAMA_CURL=OFF','-DGGML_CPU_ARM_ARCH=armv8.2-a+fp16+dotprod+i8mm']
subprocess.run(cmd,check=True);subprocess.run([str(a.cmake),'--build',str(build),'--target','dataeater-moe','-j4'],check=True)
binary=build/'dataeater-moe';dest=here.parent/'app/src/main/jniLibs/arm64-v8a/libdataeater_moe.so';dest.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(binary,dest)
subprocess.run([str(a.ndk.resolve()/'toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip'),str(dest)],check=True)
print(json.dumps({'binary':str(dest),'sha256':hashlib.sha256(dest.read_bytes()).hexdigest()}))
