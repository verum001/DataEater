# Third-party notices

Original DataEater Linux and included DataEater builder source: Apache-2.0; see LICENSE. The included builder snapshot originates from verum001/DataEater-builder and retains its original source notices.

Runtime dependencies are installed separately and retain their own licences:

- Qt/PySide6 and Shiboken6: Qt’s LGPL/GPL/commercial licensing; https://doc.qt.io/qtforpython-6/licenses.html
- LiteRT-LM: Apache-2.0; https://github.com/google-ai-edge/LiteRT-LM
- llama-cpp-python and its bundled llama.cpp/GGML: MIT; https://github.com/abetlen/llama-cpp-python and https://github.com/ggml-org/llama.cpp. The separately installed Python distribution retains its licence under `llama_cpp_python-*.dist-info/licenses/`.
- NumPy: BSD-3-Clause; https://numpy.org/doc/stable/license.html. Jinja2 and MarkupSafe: BSD-3-Clause; https://palletsprojects.com/. DiskCache: Apache-2.0; https://grantjenks.com/docs/diskcache/.
- PyMuPDF/MuPDF: AGPL/commercial licensing; https://pymupdf.readthedocs.io/en/latest/about.html#license
- cryptography: Apache-2.0 or BSD; https://cryptography.io/en/latest/faq/#what-is-the-license
- cffi: MIT; pycparser: BSD; typing-extensions: Python Software Foundation licence.
- Tesseract OCR, invoked locally through the PDF runtime: Apache-2.0; https://github.com/tesseract-ocr/tesseract

The Apache licence for original code does not relicense these dependencies, model weights, manuals or pack content. Distribution of a combined application must respect all dependency terms, including PyMuPDF’s AGPL requirements or an appropriate commercial licence. No bundled binary release is published by this development setup.
