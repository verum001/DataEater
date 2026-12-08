"""Conservative literal identity checks for explicitly labelled technical codes."""
import re

_LETTER = r'[^\W\d_]'
_CODE = _LETTER + r'{1,4}[-‐‑–]?[0-9]{1,6}'
_LEFT, _RIGHT = r'(?<!\w)', r'(?!\w)'
_LABEL = (r'(?:fuses?|(?:(?:fault|error)\s+)?codes?|dtc|предохранител' + _LETTER +
          r'*|код(?:а|у|ом|е|ы|ов|ах)?(?:\s+(?:ошиб' + _LETTER +
          r'*|неисправност' + _LETTER + r'*))?)')
_CODES = re.compile(_LEFT + _CODE + _RIGHT, re.IGNORECASE)
_LABELLED = (
    re.compile(_LEFT + _LABEL + _RIGHT + r'\s*[:#№]?\s*'
               r'(?:(?:is|are|number|no|номер|номером|под|это)\s+){0,3}' + _CODE + _RIGHT, re.IGNORECASE),
    re.compile(_LEFT + _CODE + _RIGHT + r'\s+' + _LABEL + _RIGHT, re.IGNORECASE),
)
_RANGE = re.compile(_LEFT + _CODE + r'\s*[-–/]\s*[0-9]', re.IGNORECASE)


def explicit_code_pattern(question):
    """Require literal evidence only for one unambiguous, explicitly labelled code.

    Preserve leading zeros, letter scripts and hyphen presence. Multiple codes,
    shorthand ranges and unlabelled model numbers retain ordinary lexical search.
    Matching a code is a candidate filter, never proof that a passage answers a question.
    """
    codes = list(_CODES.finditer(question))
    if len(codes) != 1 or _RANGE.search(question):
        return None
    code = codes[0]
    if not any(m.start() <= code.start() < m.end() for pattern in _LABELLED for m in pattern.finditer(question)):
        return None
    literal = code.group().translate(str.maketrans('‐‑–', '---'))
    expression = '[-‐‑–]'.join(re.escape(part) for part in literal.split('-'))
    return re.compile(_LEFT + expression + _RIGHT, re.IGNORECASE)
