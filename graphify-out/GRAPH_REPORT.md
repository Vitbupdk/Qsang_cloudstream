# Graph Report - w291-cloudstream  (2026-11-24)

## Corpus Check
- cluster-only mode — file stats not available

## Summary
- 520 nodes · 962 edges · 35 communities (3 shown, 32 thin omitted)
- Extraction: 99% EXTRACTED · 1% INFERRED · 0% AMBIGUOUS · INFERRED: 13 edges (avg confidence: 0.85)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `5e346318`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- HoathinhAiYtProvider
- BlankFragment.kt
- Yanhh3dProvider
- HhhtqProvider
- HhtqIoProvider
- HhkungfuProvider
- HhpandaProvider
- HhtqShProvider
- HoatHinh3dProvider
- Hh3dProvider
- HhtqVietsubProvider
- build.yml
- KkphimProvider
- HhkungfuPlugin.kt
- HhpandaPlugin.kt
- HhtqShPlugin.kt
- HhtqVietsubPlugin.kt
- HoatHinh3dPlugin.kt
- HoathinhAiYtPlugin.kt

## God Nodes (most connected - your core abstractions)
1. `HoathinhAiYtProvider` - 44 edges
2. `HhkungfuProvider` - 27 edges
3. `HhpandaProvider` - 27 edges
4. `HhtqShProvider` - 27 edges
5. `HoatHinh3dProvider` - 27 edges
6. `HhtqVietsubProvider` - 26 edges
7. `Yanhh3dProvider` - 23 edges
8. `HhhtqProvider` - 23 edges
9. `HhtqIoProvider` - 22 edges
10. `Hh3dProvider` - 20 edges

## Surprising Connections (you probably didn't know these)
- `BlankFragment` --references--> `ExamplePlugin`  [EXTRACTED]
  ExampleProvider/src/main/kotlin/com/example/BlankFragment.kt → ExampleProvider/src/main/kotlin/com/example/ExamplePlugin.kt

## Import Cycles
- None detected.

## Communities (35 total, 32 thin omitted)

### Community 0 - "HoathinhAiYtProvider"
Cohesion: 0.10
Nodes (5): HoathinhAiYtProvider, CachedLoad, ChapterEntry, ParsedItem, VttCue

### Community 1 - "BlankFragment.kt"
Cohesion: 0.09
Nodes (3): BlankFragment, ExamplePlugin, ExampleProvider

### Community 12 - "build.yml"
Cohesion: 0.08
Nodes (23): runs-on, steps, concurrency, cancel-in-progress, group, jobs, build, name (+15 more)

## Knowledge Gaps
- **32 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `HoathinhAiYtProvider` connect `HoathinhAiYtProvider` to `HoathinhAiYtProvider.kt`, `HoathinhAiYtPlugin.kt`?**
  _High betweenness centrality (0.148) - this node is a cross-community bridge._
- **Should `HoathinhAiYtProvider` be split into smaller, more focused modules?**
  _Cohesion score 0.10374149659863946 - nodes in this community are weakly interconnected._
- **Why does `HoatHinh3dProvider` connect `HoatHinh3dProvider` to `HoathinhAiYtProvider.kt`, `HoatHinh3dPlugin.kt`?**
  _High betweenness centrality (0.096) - this node is a cross-community bridge._
- **Should `BlankFragment.kt` be split into smaller, more focused modules?**
  _Cohesion score 0.08858858858858859 - nodes in this community are weakly interconnected._
- **Why does `HhkungfuProvider` connect `HhkungfuProvider` to `HoathinhAiYtProvider.kt`, `HhkungfuPlugin.kt`?**
  _High betweenness centrality (0.096) - this node is a cross-community bridge._
- **Should `Yanhh3dProvider` be split into smaller, more focused modules?**
  _Cohesion score 0.09682539682539683 - nodes in this community are weakly interconnected._
- **Should `HhhtqProvider` be split into smaller, more focused modules?**
  _Cohesion score 0.10420168067226891 - nodes in this community are weakly interconnected._