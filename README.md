[![JitPack](https://jitpack.io/v/micycle1/Clipper2-java.svg)](https://jitpack.io/#micycle1/Clipper2-java)

# Clipper2-java

A Java port of [Clipper2](https://github.com/AngusJohnson/Clipper2), a fast and robust library for 2D polygon clipping and offsetting.

- **Boolean operations** on polygons and polylines: intersection, union, difference, XOR
- **Offsetting** (inflating/deflating) of polygons and polylines
- **Rectangle clipping**, a faster path for clipping to a rectangle
- **Minkowski** sum and difference
- **Utilities**: area, bounds, point-in-polygon, path simplification and more

It follows the behaviour of Clipper2 3.0 (C++ only), while keeping an interface close to Clipper2's C# version, which ended at 2.0.1.

## Installation

Requires Java 8 or later. Available from [JitPack](https://jitpack.io/#micycle1/Clipper2-java); replace `VERSION` with the version on the badge above.

```xml
<repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
</repository>

<dependency>
    <groupId>com.github.micycle1</groupId>
    <artifactId>Clipper2-java</artifactId>
    <version>VERSION</version>
</dependency>
```

For Gradle, add `maven { url 'https://jitpack.io' }` to your repositories and depend on `com.github.micycle1:Clipper2-java:VERSION`.

## Usage

```java
import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.*;
import com.github.micycle1.clipper2.offset.*;

Paths64 subject = new Paths64();
Paths64 clip = new Paths64();
subject.add(Clipper.makePath(new int[] { 100, 50, 10, 79, 65, 2, 65, 98, 10, 21 })); // x, y, x, y, ...
clip.add(Clipper.makePath(new int[] { 98, 63, 4, 68, 77, 8, 52, 100, 19, 12 }));

Paths64 union = Clipper.union(subject, clip, FillRule.NonZero);
Paths64 inflated = Clipper.inflatePaths(union, 10, JoinType.Round, EndType.Polygon);
```

The static methods in `Clipper` cover most needs. Use `Clipper64` / `ClipperD` directly for open paths, nested results (`PolyTree`) or engine reuse, and `ClipperOffset` for finer control over offsetting.

### Choosing a coordinate type

Clipper2 computes with integers for numerical robustness.

- `Path64` / `Paths64` hold `long` coordinates, and are the fastest and most robust choice.
- `PathD` / `PathsD` hold `double` coordinates for convenience. They are scaled and rounded to integers internally, by default to 2 decimal places (8 for `inflatePaths`); most methods accept a `precision` argument to change this.

## Benchmark

Intersection time compared with [clipper-java](https://github.com/lightbringer/clipper-java), a port of the original Clipper (JDK 25, Ryzen 7 5800X; lower is better):

| Edges | Clipper1 (s) | Clipper2-java (s) | Speedup |
|------:|-------------:|------------------:|--------:|
| 1000 | 0.156 ± 0.011 | 0.089 ± 0.004 | 1.8× |
| 2000 | 1.023 ± 0.143 | 0.370 ± 0.015 | 2.8× |
| 4000 | 10.284 ± 0.892 | 3.855 ± 0.211 | 2.7× |