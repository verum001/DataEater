# Reproduce the hierarchy validation

Only invented CC0 fixtures are distributed. `documents.json` supplies source text and declared ancestry; `questions.json` is separate. Neither is independent accuracy evidence. The example is format1 with optional source metadata; do not use its values on real machinery.

From the DataEater PR checkout:

```sh
python3 -m unittest discover -s tools/hierarchy -p 'test_*.py'
python3 tools/hierarchy/benchmark.py --output-dir /tmp/dataeater-hierarchy-results
python3 tools/hierarchy/scale.py
```

The frozen lexical reference is copied from the tested Linux Beta engine, including its pre-existing explicit-code guard. It is a validation reference, not a second product backend. The tiny trusted-fixture reader in the benchmark is not an app reader for untrusted packs. Each method runs25warm repetitions per question in a separate block; timings have method-order/cache limitations. Construction measures Python allocations with tracemalloc. Model inference, native runtime allocations, archive IO and battery are excluded. Results vary by host.

Android validation uses `BuilderHierarchyTest`, the shared17cases under app/src/test/resources and the example archive. The companion builder PR runs `python3 -m unittest discover -s tools/tests -p 'test_*.py'` in its normal environment.

Raw measured files: measurements.json and scale.json. The finding is bounded parent-context coverage with unchanged primary ranking, not a demonstrated improvement in generated-answer accuracy. See ../../docs/HIERARCHY.md for the schema, limits, migration and adoption decision. No original manuals, model weights, owner chats or keys are included.
