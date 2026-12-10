"""Cheap format checks before native parsing; not a model trust certificate."""
from pathlib import Path
import re
import struct

MODEL_SUFFIXES = ('.litertlm', '.gguf')
MODEL_LIMIT = 8 * 1024**3


def validate_model(path, suffix=None):
    path = Path(path)
    suffix = (suffix or path.suffix).lower()
    if suffix not in MODEL_SUFFIXES:
        raise ValueError('Choose a .litertlm or single-file .gguf text model.')
    if not path.is_file() or path.stat().st_size > MODEL_LIMIT:
        raise ValueError('Model is missing or exceeds the supported 8 GiB size.')
    if suffix == '.gguf' and re.search(r'-\d{5}-of-\d{5}\.gguf$', path.name, re.I):
        raise ValueError('Split GGUF models are not supported. Choose a single-file model.')
    with path.open('rb') as stream:
        header = stream.read(24)
    if suffix == '.litertlm':
        if header[:8] != b'LITERTLM':
            raise ValueError('This file is not a LiteRT-LM model.')
    elif len(header) != 24 or header[:4] != b'GGUF':
        raise ValueError('This file is not a GGUF model.')
    else:
        version, tensors, fields = struct.unpack('<IQQ', header[4:])
        if version not in (2, 3) or not 0 < tensors <= 100000 or not 0 < fields <= 100000:
            raise ValueError('Unsupported or malformed GGUF header (versions 2 and 3 supported).')
    return suffix
