[![](https://jitpack.io/v/micycle1/Clipper2-java.svg)](https://jitpack.io/#micycle1/Clipper2-java)

# Clipper2-java
A Java port of _[Clipper2](https://github.com/PolyClipping/Clipper2)_, an open source freeware library that performs robust 2D line and polygon clipping, and offsetting.

## What is Clipper2-java?

Clipper2-java is a fast planar geometry library for:

- **Boolean clipping** of polygons and polylines: `Intersection`, `Union`, `Difference`, `Xor`
- **Offsetting / buffering** (inflate/deflate) of closed polygons and open polylines (`ClipperOffset` / `Clipper.InflatePaths`)
- **Rectangle clipping** for polygons and polylines (`RectClip`, `RectClipLines`)
- **Minkowski sum/difference**
- Utilities: area, bounds, orientation, simplification (RDP), trimming duplicates/collinear vertices

## Usage

### Overview

The behaviour of *Clipper2-java* follows version 3.0 of Clipper2, which is C++ only. Its interface still aims to match the C# version that Clipper2 shipped up to version 2.0.1.

For simple use cases, the static methods in `Clipper` class are sufficient.

For advanced scenarios (open paths, PolyTree nesting, reusing engines), use `Clipper64` / `ClipperD` directly.

### Coordinates & precision

Note Clipper2’s core algorithms operate on **integer coordinates** for numerical robustness.

- Use **`Path64` / `Paths64`** (with `long` coordinates) for best performance and robustness.
- Use **`PathD` / `PathsD`** (with `double` coordinates) for convenience. These are **scaled and rounded to integers internally** using a user-specified precision.

### Example

```java
Paths64 subj = new Paths64();
Paths64 clip = new Paths64();
subj.add(Clipper.makePath(new int[] { 100, 50, 10, 79, 65, 2, 65, 98, 10, 21 }));
clip.add(Clipper.makePath(new int[] { 98, 63, 4, 68, 77, 8, 52, 100, 19, 12 }));
Paths64 solution = Clipper.union(subj, clip, FillRule.NonZero);
solution.get(0).forEach(p -> System.out.println(p.toString()));
```

### Installation (Maven / Gradle)

*Clipper2-java* is available as a Maven/Gradle artifact via [Jitpack](https://jitpack.io/#micycle1/Clipper2-java).

## Benchmark
_lightbringer's_ Java [port](https://github.com/lightbringer/clipper-java) of Clipper1 is benchmarked against this project in the benchmarks. *Clipper2-java* is faster: about 1.7x at 1000 edges, and about 2.6x at 2000 and 4000 edges (JDK 25, Ryzen 7 5800X).
```
Benchmark               (edgeCount)  Mode  Cnt   Score   Error  Units
Clipper1.Intersection         1000  avgt   15   0.156 ± 0.011   s/op
Clipper1.Intersection         2000  avgt   15   1.023 ± 0.143   s/op
Clipper1.Intersection         4000  avgt   15  10.284 ± 0.892   s/op
Clipper2.Intersection         1000  avgt   15   0.091 ± 0.007   s/op
Clipper2.Intersection         2000  avgt   15   0.389 ± 0.018   s/op
Clipper2.Intersection         4000  avgt   15   3.943 ± 0.156   s/op
```
