# Dataset attribution and licensing

`corpus.json` and the XQuAD-derived entries of `questions.json` adapt **XQuAD** by Mikel Artetxe, Sebastian Ruder and Dani Yogatama / Google DeepMind, based on SQuAD v1.1 by Pranav Rajpurkar and colleagues and Wikipedia contributors, with professional translations. Distributed under **CC BY-SA 4.0**, whose full text is in CC-BY-SA4.0.txt. Source: https://github.com/google-deepmind/xquad at the revision and hashes in provenance.json. Original article titles, language, original paragraph position and pinned dataset URLs are retained in every passage. Wikipedia article names identify their contributors/history at https://en.wikipedia.org/wiki/TITLE (replace TITLE with the retained article title). XQuAD translations are attributed to the XQuAD authors/contributors.

Changes: extracted paragraphs and technical question subset; added stable source IDs, citation fields, hashes, scopes and review labels. Original paragraph text, question text and answer annotations are unchanged. Reorganizing a subset is an adaptation. This adaptation of XQuAD is also CC BY-SA 4.0. No endorsement is implied. Article excerpts are historical benchmark text, not current technical instructions.

Reference: Artetxe, M., Ruder, S., Yogatama, D. (2019), *On the Cross-lingual Transferability of Monolingual Representations*, https://arxiv.org/abs/1910.11856 . XQuAD is not an officially supported Google product.

Entries prefixed `fixture:`, `supplement:` and `negative:` are original fictional DataEater test fixtures and annotations under the repository Apache-2.0 licence. They do not describe real equipment. Their labels still need an independent reviewer. The remainder of the source code remains Apache-2.0; this benchmark licence does not relicense app code.
