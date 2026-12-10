#!/usr/bin/env python3
"""Read-only stable/Beta source comparison; never promotes changes."""
from pathlib import Path
import hashlib,json
root=Path(__file__).resolve().parents[2];a=root/'DataEater_linux/src';b=root/'DataEater_linux_beta/src'
def hashes(folder):return {str(p.relative_to(folder)):hashlib.sha256(p.read_bytes()).hexdigest() for p in folder.rglob('*.py')}
x=hashes(a);y=hashes(b)
print(json.dumps({'only_stable':sorted(x.keys()-y.keys()),'only_beta':sorted(y.keys()-x.keys()),'different':sorted(k for k in x.keys()&y.keys() if x[k]!=y[k])},indent=2))
