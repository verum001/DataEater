"""One writer per desktop profile; stable and Beta remain independent."""
import fcntl,os
from pathlib import Path

def acquire(root):
    root=Path(root);root.mkdir(parents=True,exist_ok=True,mode=0o700)
    fd=os.open(root/'.instance.lock',os.O_CREAT|os.O_RDWR|os.O_NOFOLLOW,0o600)
    try:fcntl.flock(fd,fcntl.LOCK_EX|fcntl.LOCK_NB)
    except BaseException:os.close(fd);raise
    return fd
