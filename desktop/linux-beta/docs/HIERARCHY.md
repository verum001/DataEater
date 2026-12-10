# Knowledge-pack hierarchy and required context

DataEater 0.2.0.2 on Android and Linux reads optional source-local hierarchy metadata. Existing text and encrypted packs remain readable. Format-2 illustrated packs include original PNG assets and searchable descriptions, tied to exact source fingerprints, physical PDF pages and passage IDs. A text model searches the descriptions; it does not gain image vision from a displayed picture.

## Optional navigation (hierarchy version 1)

Document → chapter → section → subsection → original passage IDs. Typed table, figure and procedure nodes, parent and related links preserve source organization without duplicating technical prose. PDF bookmarks supply navigation; missing or uncertain headings remain candidates. Producer review labels and hash checks do not authenticate a publisher or certify factual correctness.

At most two whole reviewed/publisher parent passages may be added within 2,000 extra characters. Global lexical search and exact-code matching remain in place. There is no mandatory embedding model, cloud dependency or automatic LLM tree traversal.

## Required original context (hierarchy version 2)

The optional root `required_context` map associates a technical passage ID with up to eight required original passage IDs from the same source. Each endpoint needs a reviewed/publisher owning node. Missing, duplicate, self, cross-source and nested dependencies are rejected. Existing graph/page/source checks remain: 8,192 nodes, depth 12, 100,000 links, 1 MiB per source and 4 MiB per pack.

Search establishes the primary match from its own evidence. Dependencies cannot establish an exact-code match. The planner retains or removes each complete fact-and-context group; shared requirements appear once and citations follow the retained set. If a complete group cannot fit, generation stops with a clear error. No individual passage is cut to fit.

```mermaid
flowchart LR
 Q[Question] --> S[Global indexed search]
 S --> F[Matching original passage]
 F --> W[Required original conditions]
 F --> I[Linked original image]
 W --> G[Whole evidence group]
 F --> G
 G --> A[Answer with exact source references]
 I --> A
```

The highest-ranked retained primary diagram is shown first. Other retained images are under Supporting pages, loaded when expanded. Saved chats retain these roles; old chats without roles keep their previous presentation. Each image is revalidated against the exact pack and source. Model prose cannot select arbitrary files or URLs.

## Creation and compatibility

The existing AI optimisation ZIP workflow supports checked illustrated returns and optional version-2 metadata. Strong AI can inspect original pages and write image descriptions and reviewed links; the app validates structure and fingerprints. Source review is still required: a valid but incorrect association can mislead retrieval. No automatic technical rewriting, modernisation or dependency inference is performed.

Version 2 requires DataEater 0.2.0.2 or newer. Older readers must reject it; do not strip required links or relabel it as version 1. Version-1 navigation remains supported. Illustrated encryption remains unsupported and is explicitly refused; encrypted text-pack licensing is unchanged. Models and manuals retain separate terms.
