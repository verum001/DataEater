"""Text compatibility for legacy string-only ChatML metadata. No file-name routing."""
from pathlib import Path
BASE="{% for message in messages %}{{ '<|im_start|>' + message.role + '\\n' }}{% if message.content is string %}{{ message.content }}{% else %}{% for part in message.content %}{% if part.type == 'text' %}{{ part.text }}{% endif %}{% endfor %}{% endif %}{{ '<|im_end|>\\n' }}{% endfor %}{{ '<|im_start|>assistant\\n' }}"
def template_for(path,mode='auto'):
    if mode=='embedded':return None
    with Path(path).open('rb') as f:header=f.read(256*1024)
    legacy=(b'<|im_start|>' in header and b'message.content is string' in header and b"set content = ''" in header)
    if mode=='chatml' or legacy:
        return BASE+("{{ '<think>\\n\\n</think>\\n\\n' }}" if b'enable_thinking' in header else '')
    return None
