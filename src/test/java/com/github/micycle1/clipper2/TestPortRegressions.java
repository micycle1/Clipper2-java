package com.github.micycle1.clipper2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.github.micycle1.clipper2.core.ClipType;
import com.github.micycle1.clipper2.core.FillRule;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.PathD;
import com.github.micycle1.clipper2.core.PathType;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.PathsD;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.PointD;
import com.github.micycle1.clipper2.core.Rect64;
import com.github.micycle1.clipper2.core.RectD;
import com.github.micycle1.clipper2.engine.Clipper64;
import com.github.micycle1.clipper2.engine.ClipperD;
import com.github.micycle1.clipper2.offset.EndType;
import com.github.micycle1.clipper2.offset.JoinType;
import com.github.micycle1.clipper2.rectclip.RectClipLines64;

/**
 * Regression tests for faults of the Java port itself (these have no upstream
 * counterpart).
 */
class TestPortRegressions {

	private static Path64 square(long min, long max) {
		return Clipper.makePath(new long[] { min, min, max, min, max, max, min, max });
	}

	private static void shift(Paths64 paths) {
		for (Path64 path : paths) {
			for (Point64 pt : path) {
				pt.x += 1000;
			}
		}
	}

	@Test
	void testEditingSolutionLeavesInputAndClipperIntact() {
		Paths64 subject = new Paths64(square(0, 100)), clip = new Paths64(square(50, 150));
		Clipper64 clipper = new Clipper64();
		clipper.addSubject(subject);
		clipper.addClip(clip);
		Paths64 first = new Paths64(), second = new Paths64();
		clipper.execute(ClipType.Union, FillRule.NonZero, first);
		String expected = first.toString();
		shift(first);

		assertEquals(new Paths64(square(0, 100)), subject);
		assertEquals(new Paths64(square(50, 150)), clip);
		clipper.execute(ClipType.Union, FillRule.NonZero, second);
		assertEquals(expected, second.toString());
	}

	@Test
	void testEditingInputLeavesClipperIntact() {
		Paths64 subject = new Paths64(square(0, 100));
		Clipper64 clipper = new Clipper64();
		clipper.addSubject(subject);
		shift(subject);
		Paths64 solution = new Paths64();
		clipper.execute(ClipType.Union, FillRule.NonZero, solution);
		assertEquals(new Rect64(0, 0, 100, 100).asPath(), Clipper.getBounds(solution).asPath());
	}

	@Test
	void testEditingRectClipSolutionLeavesInputIntact() {
		Rect64 rect = new Rect64(0, 0, 100, 100);
		Paths64 subject = new Paths64(square(10, 90), square(20, 120));
		shift(Clipper.rectClip(rect, subject));
		assertEquals(new Paths64(square(10, 90), square(20, 120)), subject);
		shift(Clipper.rectClipLines(rect, subject));
		assertEquals(new Paths64(square(10, 90), square(20, 120)), subject);
	}

	@Test
	void testClipperGetBoundsWithUnlinkedVertices() {
		Clipper64 clipper = new Clipper64();
		clipper.addSubject(Clipper.makePath(new long[] { 0, 0, 10, 0, 10, 20, 0, 0 })); // explicitly closed
		clipper.addSubject(Clipper.makePath(new long[] { -5, 5 }));
		assertEquals(new Rect64(-5, 0, 10, 20).asPath(), clipper.getBounds().asPath());
	}

	@Test
	void testClipperGetBoundsWithFlatOpenPaths() {
		Clipper64 clipper = new Clipper64();
		assertEquals(new Rect64().asPath(), clipper.getBounds().asPath()); // nothing loaded
		clipper.addOpenSubject(Clipper.makePath(new long[] { 10, 20, 100, 20 }));
		assertEquals(new Rect64(10, 20, 100, 20).asPath(), clipper.getBounds().asPath());

		clipper.clear();
		clipper.addOpenSubject(Clipper.makePath(new long[] { 10, 20, 10, 100 }));
		assertEquals(new Rect64(10, 20, 10, 100).asPath(), clipper.getBounds().asPath());
	}

	@Test
	void testClipperGetBoundsWithReuseableData() {
		Clipper64.ReuseableDataContainer64 data = new Clipper64().new ReuseableDataContainer64();
		data.addPaths(new Paths64(square(10, 90)), PathType.Subject, false);
		Clipper64 clipper = new Clipper64();
		clipper.addReuseableData(data);
		assertEquals(new Rect64(10, 10, 90, 90).asPath(), clipper.getBounds().asPath());

		clipper.addClip(square(50, 150));
		assertEquals(new Rect64(10, 10, 150, 150).asPath(), clipper.getBounds().asPath());
	}

	@Test
	void testClipperDRejectsOutOfRangeInput() {
		PathD big = Clipper.makePath(new double[] { -1e18, -1e18, 1e18, -1e18, 1e18, 1e18 });
		ClipperD clipper = new ClipperD(2);
		assertThrows(IllegalArgumentException.class, () -> clipper.addSubject(big));
		assertThrows(IllegalArgumentException.class, () -> clipper.addSubjects(new PathsD(Arrays.asList(big))));

		// the largest that fits is still accepted
		clipper.addSubject(Clipper.makePath(new double[] { 0, 0, 2.3e16, 0, 2.3e16, 2.3e16 }));
		assertTrue(clipper.execute(ClipType.Union, FillRule.NonZero, new PathsD()));
	}

	@Test
	void testRectDIsRoundedWhenScaled() {
		// 0.29 * 100 is slightly under 29
		PathsD subject = new PathsD(Arrays.asList(Clipper.makePath(new double[] { 0, 0, 2, 0, 2, 2, 0, 2 })));
		RectD bounds = Clipper.getBounds(Clipper.rectClip(new RectD(0.29, 0.29, 1.15, 1.15), subject));
		assertEquals(0.29, bounds.left, 1e-9);
		assertEquals(0.29, bounds.top, 1e-9);
		assertEquals(1.15, bounds.right, 1e-9);
		assertEquals(1.15, bounds.bottom, 1e-9);
		assertEquals(1, Clipper.rectClip(new RectD(0.28, 0, 0.29, 1), subject).size());
	}

	@Test
	void testRectClipLinesWithListArgument() {
		List<Path64> lines = Arrays.asList(Clipper.makePath(new long[] { -10, 50, 110, 50 }));
		Paths64 solution = new RectClipLines64(new Rect64(0, 0, 100, 100)).execute(lines);
		assertEquals(new Paths64(Clipper.makePath(new long[] { 0, 50, 100, 50 })), solution);
	}

	@Test
	void testMinkowskiWithEmptyPath() {
		Path64 pattern = square(0, 10);
		for (boolean isClosed : new boolean[] { true, false }) {
			assertTrue(Clipper.minkowskiSum(pattern, new Path64(), isClosed).isEmpty());
			assertTrue(Clipper.minkowskiDiff(pattern, new Path64(), isClosed).isEmpty());
			assertTrue(Clipper.minkowskiSum(new Path64(), pattern, isClosed).isEmpty());
		}
	}

	@Test
	void testStripNearDuplicatesAtEndOfClosedPath() {
		PathD point = new PathD(Arrays.asList(new PointD(1, 1)));
		assertEquals(1, Clipper.stripNearDuplicates(point, 0.01, true).size());

		PathD path = Clipper.makePath(new double[] { 0, 0, 10, 0, 10, 10, -0.09, 0, 0.06, 0 });
		assertEquals(3, Clipper.stripNearDuplicates(path, 0.01, true).size());
	}

	@Test
	void testOffsetComparesAreasExactly() {
		// these areas are equal as doubles, though the second is larger by 1. The two are
		// wound oppositely, so ranking them wrongly mistakes the outer for a hole.
		final long s = 1L << 31;
		Path64 a = Clipper.makePath(new long[] { 0, 0, s, 0, s, s, 0, s });
		Path64 b = Clipper.makePath(new long[] { 0, 0, 0, 8, -1, 9, 0, 10, 0, s, s, s, s, 0 });
		double area1 = Clipper.area(Clipper.inflatePaths(new Paths64(a, b), 10, JoinType.Miter, EndType.Polygon));
		double area2 = Clipper.area(Clipper.inflatePaths(new Paths64(b, a), 10, JoinType.Miter, EndType.Polygon));
		assertEquals(area1, area2);
	}

	private static void assertSegsIntersect(boolean expected, boolean inclusive, Point64 a, Point64 b, Point64 c, Point64 d) {
		// neither the order nor the direction of the segments should matter
		Point64[][] segs1 = { { a, b }, { b, a } }, segs2 = { { c, d }, { d, c } };
		for (Point64[] s1 : segs1) {
			for (Point64[] s2 : segs2) {
				assertEquals(expected, InternalClipper.segsIntersect(s1[0], s1[1], s2[0], s2[1], inclusive));
				assertEquals(expected, InternalClipper.segsIntersect(s2[0], s2[1], s1[0], s1[1], inclusive));
			}
		}
	}

	@Test
	void testInclusiveSegsIntersect() {
		Point64 a = new Point64(0, 0), b = new Point64(10, 0);
		// disjoint, though one segment's line passes through an end of the other
		assertSegsIntersect(false, true, a, b, new Point64(0, 20), new Point64(0, 30));
		// touching at a shared end point, and at an end point within the other segment
		assertSegsIntersect(true, true, a, b, b, new Point64(10, 10));
		assertSegsIntersect(false, false, a, b, b, new Point64(10, 10));
		assertSegsIntersect(true, true, a, b, new Point64(5, 0), new Point64(5, 10));
		// crossing
		assertSegsIntersect(true, true, a, b, new Point64(5, -5), new Point64(5, 5));
	}

	@Test
	void testPointDEqualityIsExact() {
		PointD a = new PointD(0.0, 1.0), near = new PointD(5e-13, 1.0);
		assertNotEquals(a, near);
		assertTrue(PointD.opEquals(a, near));
		assertFalse(PointD.opNotEquals(a, near));

		PointD negativeZero = new PointD(-0.0, 1.0);
		assertEquals(a, negativeZero);
		assertEquals(a.hashCode(), negativeZero.hashCode());

		PointD nan = new PointD(Double.NaN, 1.0);
		assertEquals(nan, nan.clone());
		assertEquals(nan.hashCode(), nan.clone().hashCode());
	}

}
