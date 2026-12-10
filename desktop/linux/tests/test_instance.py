import sys,tempfile,unittest,os
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from dataeater_linux.instance import acquire
class Instance(unittest.TestCase):
 def test_single_writer_and_independent_beta(self):
  with tempfile.TemporaryDirectory() as temp:
   root=Path(temp);a=acquire(root/'stable');b=acquire(root/'beta')
   try:
    with self.assertRaises(BlockingIOError):acquire(root/'stable')
   finally:os.close(a);os.close(b)
   reopened=acquire(root/'stable');os.close(reopened)
if __name__=='__main__':unittest.main()
