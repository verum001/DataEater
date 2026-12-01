# Free online model checks — DataEater 1.3.1

8 October 2026 · vivo V2453A / Android 16. Tests used an invented PX-17 manual, not real equipment instructions. All chosen model IDs were verified as zero-priced in the live OpenRouter catalog. No API keys or private chats are included.

| Model | Observed behavior |
| --- | --- |
| Cohere North Mini Code (free) | Completed all five initial cases. Extracted 380 bar and 12 months correctly, refused the missing torque, and separated general background in Flexible mode. Final same-question replies were 26 words (Short), 49 (Normal), and 55 (Detailed). A useful starting point for further extraction tests. |
| Apodex 1.1 Mini (free) | Balanced and Flexible replies were coherent; Flexible labelled background and refused to invent torque. Final Strict Normal and Detailed stayed close to the reference, at 56 and 41 words. Short was unreliable: some requests exhausted the 2,048-token budget without visible text, including a foreground retry. Use Normal or try another model when this happens. |
| Google Gemma 4 26B A4B IT (free) | All five initial attempts returned HTTP 429 recovery errors. This run cannot establish its answer quality; the route was unavailable due to congestion or a request limit. |

Length is guidance, not an exact word count. Detailed can be shorter than Normal when the source contains few facts. Short must retain essential warnings.

The first Detailed Strict test with Cohere added unreferenced mechanisms and extra cooling advice. The final instruction explicitly forbids adding mechanisms, reasons or steps absent from the reference. Its follow-up was shorter and removed most additions, but still inferred heat dissipation and an injury rationale. Strict prompting reduces drift; it does not verify every sentence. Check important answers against the actual source.

The original 384-token Short budget produced empty Apodex replies. Final online budgets are 2,048 / 3,072 / 4,096 for Short / Normal / Detailed, leaving more space for internal reasoning. Truncated replies remain incomplete and are excluded from chat memory. The recovery message suggests a longer length or another model. No automatic paid fallback is used. Reasoning-token counts were not captured; the headroom rationale follows [OpenRouter’s documented reasoning limits](https://openrouter.ai/docs/guides/best-practices/reasoning-tokens).

There were 15 initial comparison cases, six final same-question length cases, and one foreground retry. Earlier exploratory attempts are also retained. Background instrumentation was suspended on this phone: launching DataEater released the process. Those affected timings and failures are recorded separately from usable foreground replies and must not be treated as model capability or provider speed measurements. The final Apodex Short retry still hit its output budget while foreground.

This is a small synthetic sample with no statistical accuracy claim. Timings include network and provider latency, not local phone inference speed. Two models produced assessable answers; the third produced only recovery errors. Results can change with provider availability and model updates.

Detailed synthetic prompts and responses are kept in the private device benchmark records.
