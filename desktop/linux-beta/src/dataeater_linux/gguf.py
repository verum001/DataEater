"""Direct CPU llama.cpp adapter. No server, auto-download or remote tokenizer."""
import threading
from .templates import BASE

CONTEXT = 2048


class GGUF:
    def __init__(self, path):
        try:
            from llama_cpp import Llama
        except ImportError as error:
            raise ValueError('GGUF runtime is missing. Install the pinned Linux Beta requirements.') from error
        self.model = Llama(model_path=str(path), n_ctx=CONTEXT, n_batch=128,
                           n_threads=4, n_threads_batch=4, n_gpu_layers=0,
                           use_mmap=True, verbose=False)
        self.cancelled = threading.Event()
        try:
            if int(self.model.metadata.get('split.count', '1')) > 1:
                raise ValueError('Split GGUF models are not supported.')
        except BaseException:
            self.close()
            raise

    def close(self):
        self.model.close()

    def cancel_process(self):
        # Never destroy the native context from the UI thread.
        self.cancelled.set()

    def prepare(self, messages, mode):
        from llama_cpp.llama_chat_format import Jinja2ChatFormatter
        if mode not in ('auto', 'embedded', 'chatml'):
            raise ValueError('Unsupported GGUF prompt format.')
        template = BASE if mode == 'chatml' else self.model.metadata.get('tokenizer.chat_template')
        if not isinstance(template, str) or not template.strip():
            raise ValueError('GGUF has no embedded chat template. Use an instruction/chat model, or select Legacy ChatML only if its model card specifies ChatML.')
        if len(template.encode('utf-8')) > 65536:
            raise ValueError('GGUF chat template exceeds the supported size.')
        def token_text(token):
            return self.model.detokenize([token], special=True).decode('utf-8') if token >= 0 else ''
        formatter = Jinja2ChatFormatter(template, eos_token=token_text(self.model.token_eos()),
                                        bos_token=token_text(self.model.token_bos()))
        # The runtime uses an immutable Jinja sandbox, with no remote code/tokenizer.
        formatted = formatter(messages=messages, enable_thinking=False)
        if len(formatted.prompt.encode('utf-8')) > 1024**2:
            raise ValueError('GGUF rendered prompt exceeds the supported size.')
        prompt = self.model.tokenize(formatted.prompt.encode('utf-8'), add_bos=False, special=True)
        return prompt, [s for s in (formatted.stop or []) if s]

    def stream(self, prompt, stops, tokens, stop):
        from llama_cpp import StoppingCriteriaList
        def stopped(*_):
            return self.cancelled.is_set() or bool(stop and stop.is_set())
        if stopped():
            raise InterruptedError('Stopped.')
        stream = self.model.create_completion(prompt=prompt, max_tokens=tokens,
                                             temperature=.2, stream=True, stop=stops,
                                             stopping_criteria=StoppingCriteriaList([stopped]))
        try:
            for chunk in stream:
                if stopped():
                    raise InterruptedError('Stopped.')
                yield chunk['choices'][0]['text']
            if stopped():
                raise InterruptedError('Stopped.')
        finally:
            stream.close()
            # Do not reuse a partial cancelled generation as future chat evidence.
            if stopped():
                self.model.reset()
