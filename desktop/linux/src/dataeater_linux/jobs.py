from PySide6.QtCore import QObject,Signal
import threading,queue
class Jobs(QObject):
    completed=Signal(object,object);updated=Signal(str)
    def __init__(self):
        super().__init__();self.queue=queue.Queue();self.stop=threading.Event();self.busy=False
        self.thread=threading.Thread(target=self.loop,daemon=True,name='DataEater worker');self.thread.start()
    def run(self,work,done):
        if self.busy:raise ValueError('Wait for the current operation or press Stop.')
        self.busy=True;self.stop.clear();self.queue.put((work,done))
    def loop(self):
        while True:
            work,done=self.queue.get()
            if work is None:return
            try:value=work();self.completed.emit(done,(True,value))
            except BaseException as e:self.completed.emit(done,(False,e))

    def close(self):
        self.queue.put((None,None));self.thread.join(timeout=1)
