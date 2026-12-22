package com.github.micycle1.clipper2;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.PathsD;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.engine.PointInPolygonResult;
import com.github.micycle1.clipper2.offset.ClipperOffset;
import com.github.micycle1.clipper2.offset.EndType;
import com.github.micycle1.clipper2.offset.JoinType;

class TestOffsetOrientation {

	@Test
	void TestOffsettingOrientation1() {
		Paths64 subject = new Paths64(Clipper.makePath(new int[] { 0, 0, 0, 5, 5, 5, 5, 0 }));

		Paths64 solution = Clipper.inflatePaths(subject, 1, JoinType.Round, EndType.Polygon);

		assertEquals(1, solution.size());
		// when offsetting, output orientation is positive whatever the input's
		// orientation
		assertFalse(Clipper.isPositive(subject.get(0)));
		assertTrue(Clipper.isPositive(solution.get(0)));
	}

	@Test
	void TestOffsettingOrientation2() {
		Path64 s1 = Clipper.makePath(new int[] { 20, 220, 280, 220, 280, 280, 20, 280 });
		Path64 s2 = Clipper.makePath(new int[] { 0, 200, 0, 300, 300, 300, 300, 200 });
		Paths64 subject = new Paths64(Arrays.asList(s1, s2));

		ClipperOffset co = new ClipperOffset();
		co.setReverseSolution(true);
		co.addPaths(subject, JoinType.Round, EndType.Polygon);

		Paths64 solution = new Paths64();
		co.execute(5, solution);

		assertEquals(2, solution.size());
		/*
		 * When offsetting, output orientation is positive EXCEPT when
		 * ReverseSolution == true. However, input path ORDER may not match output path
		 * order. For example, order will change whenever inner paths (holes) are
		 * defined before their container outer paths (as above). And when offsetting
		 * multiple outer paths, their order will likely change too. Due to the
		 * sweep-line algorithm used, paths with larger Y coordinates will likely be
		 * listed first.
		 */
		assertFalse(Clipper.isPositive(solution.get(0)));
	}

	@Test
	void TestOffsettingOrientation3() { // PolyClipping/Clipper2#13
		// a stray negative sliver lower than the outer path must not reverse the group
		Path64 sliver = Clipper.makePath(new long[] { 33621, 18600, 33889, 18931, 33622, 18601, 33118, 18033 });
		Path64 outer = Clipper.makePath(new long[] { 33058, 3177, 33032, 3337, 33017, 3570, 33040, 17609, 33118, 18033, 32723, 17588, 32698, 3608, 32710, 3376,
				32737, 3177 });

		Paths64 solution = Clipper.inflatePaths(new Paths64(sliver, outer), -8, JoinType.Round, EndType.Polygon);

		assertEquals(1, solution.size());
		// the sliver is a hole, so the result is the outer path's own inward offset
		assertEquals(Clipper.area(Clipper.inflatePaths(new Paths64(outer), -8, JoinType.Round, EndType.Polygon)), Clipper.area(solution));
	}

	@Test
	void TestOffsettingOrientation4() {
		// a group holding only holes takes its orientation from the outer in another
		// group
		Path64 outer = Clipper.makePath(new long[] { 0, 0, 300, 0, 300, 300, 0, 300 });
		Path64 hole = Clipper.makePath(new long[] { 100, 100, 100, 200, 200, 200, 200, 100 });

		for (int mirror = 0; mirror < 2; ++mirror) {
			for (boolean outerFirst : new boolean[] { true, false }) {
				ClipperOffset co = new ClipperOffset();
				co.addPath(outerFirst ? outer : hole, JoinType.Miter, EndType.Polygon);
				co.addPath(outerFirst ? hole : outer, JoinType.Miter, EndType.Polygon);
				Paths64 solution = new Paths64();
				co.execute(10, solution);
				assertEquals(320 * 320 - 80 * 80, Clipper.area(solution));
			}

			Collections.reverse(outer);
			Collections.reverse(hole);
		}
	}

	@Test
	void TestOffsettingOrientation5() {
		// a group wound against another is its own outer, unless it lies inside that
		// group's outer
		Path64 outer = makeSquare(0, 0, 1000, false);
		Path64 disjoint = makeSquare(2000, 0, 100, true);
		Path64 hole = makeSquare(400, 400, 200, true);

		for (boolean outerFirst : new boolean[] { true, false }) {
			Paths64 withDisjoint = outerFirst ? new Paths64(outer, disjoint) : new Paths64(disjoint, outer);
			Paths64 withHole = outerFirst ? new Paths64(outer, hole) : new Paths64(hole, outer);

			assertEquals(Arrays.asList(14308d, 1040308d), offsetAreas(withDisjoint, 10));
			assertEquals(Arrays.asList(6400d, 960400d), offsetAreas(withDisjoint, -10));
			assertEquals(Arrays.asList(-32400d, 1040308d), offsetAreas(withHole, 10));
			assertEquals(Arrays.asList(-48308d, 960400d), offsetAreas(withHole, -10));
		}
	}

	@Test
	void TestOffsettingOrientation6() {
		// the innermost enclosing path decides, so a group inside another group's hole
		// is an island
		Path64[] chain = { makeSquare(0, 0, 1000, false), makeSquare(200, 200, 500, true), makeSquare(300, 300, 100, false) };
		int[][] orders = { { 0, 1, 2 }, { 0, 2, 1 }, { 1, 0, 2 }, { 1, 2, 0 }, { 2, 0, 1 }, { 2, 1, 0 } };

		for (int[] order : orders) {
			Paths64 groups = new Paths64(chain[order[0]], chain[order[1]], chain[order[2]]);
			assertEquals(Arrays.asList(-230400d, 14308d, 1040308d), offsetAreas(groups, 10), Arrays.toString(order));
		}
	}

	@Test
	void TestOffsettingOrientation7() {
		// separate groups behave like one group when their paths' roles are unambiguous
		Path64 outer = makeSquare(0, 0, 1000, false);
		Path64 ringHole = makeSquare(500, 500, 400, true);
		Path64 touching = makeSquare(0, 400, 200, true); // first vertex on the outer's edge
		Path64 inscribed = Clipper.makePath(new long[] { 0, 500, 500, 1000, 1000, 500, 500, 0 });
		Path64 island = makeSquare(600, 600, 100, false);
		Path64 hole = makeSquare(100, 100, 100, true);

		assertEquals(oneGroupAreas(new Paths64(outer, touching), 10), offsetAreas(new Paths64(touching, outer), 10));
		assertEquals(oneGroupAreas(new Paths64(outer, inscribed), 10), offsetAreas(new Paths64(inscribed, outer), 10));

		// a group of an outer and its hole encloses an island in the hole and a hole in
		// the ring
		ClipperOffset co = new ClipperOffset();
		co.addPath(island, JoinType.Round, EndType.Polygon);
		co.addPath(hole, JoinType.Round, EndType.Polygon);
		co.addPaths(new Paths64(outer, ringHole), JoinType.Round, EndType.Polygon);
		Paths64 solution = new Paths64();
		co.execute(10, solution);
		assertEquals(oneGroupAreas(new Paths64(outer, ringHole, island, hole), 10), sortedAreas(solution));

		// the hole lies in an outer and in another group's hole of the same area, and
		// the outer decides
		Path64 frame = makeSquare(-500, -500, 2000, false);
		Path64 frameHole = makeSquare(0, 0, 1000, true);

		for (boolean outerFirst : new boolean[] { true, false }) {
			ClipperOffset tie = new ClipperOffset();
			tie.addPath(hole, JoinType.Round, EndType.Polygon);
			if (outerFirst) {
				tie.addPath(outer, JoinType.Round, EndType.Polygon);
			}
			tie.addPaths(new Paths64(frame, frameHole), JoinType.Round, EndType.Polygon);
			if (!outerFirst) {
				tie.addPath(outer, JoinType.Round, EndType.Polygon);
			}
			tie.execute(10, solution);
			assertEquals(oneGroupAreas(new Paths64(frame, frameHole, outer, hole), 10), sortedAreas(solution));
		}
	}

	@Test
	void TestOffsettingOrientation8() {
		// a container with many collinear vertices is searched through an index of its
		// edges
		Path64 corners = Clipper.makePath(new long[] { 0, 0, 1000, 0, 1000, 400, 400, 400, 400, 1000, 0, 1000 });
		Path64 lShape = new Path64();

		for (int i = 0; i < corners.size(); ++i) {
			Point64 a = corners.get(i);
			Point64 b = corners.get((i + 1) % corners.size());
			long steps = (Math.abs(b.x - a.x) + Math.abs(b.y - a.y)) / 50;

			for (long k = 0; k < steps; ++k) {
				lShape.add(new Point64(a.x + (b.x - a.x) * k / steps, a.y + (b.y - a.y) * k / steps));
			}
		}

		assertTrue(lShape.size() >= 64);
		Path64 inArm = makeSquare(100, 100, 100, true);
		Path64 touching = makeSquare(0, 500, 100, true); // first vertex on an edge's vertex
		Path64 inNotch = makeSquare(600, 600, 100, true); // inside the bounds only
		Path64 notchOuter = makeSquare(600, 600, 100, false);

		for (double delta : new double[] { 10, -10 }) {
			assertEquals(oneGroupAreas(new Paths64(lShape, inArm, touching, notchOuter), delta),
					offsetAreas(new Paths64(inNotch, inArm, touching, lShape), delta));
		}
	}

	@Test
	void TestOffsettingStrayHoles() {
		// a hole that no outer encloses contributes nothing, not even the loops of its
		// concave joins
		Path64 outer = makeSquare(0, 0, 100, false);
		Path64 stray = makeSquare(500, 500, 50, true);
		Path64 cwOuter = makeSquare(0, 0, 100, true);
		Path64 ccwStray = makeSquare(500, 500, 50, false);

		for (JoinType joinType : new JoinType[] { JoinType.Miter, JoinType.Round }) {
			for (double delta : new double[] { 10, -10 }) {
				assertEquals(Clipper.inflatePaths(new Paths64(outer), delta, joinType, EndType.Polygon),
						Clipper.inflatePaths(new Paths64(outer, stray), delta, joinType, EndType.Polygon));
				assertEquals(Clipper.inflatePaths(new Paths64(cwOuter), delta, joinType, EndType.Polygon),
						Clipper.inflatePaths(new Paths64(cwOuter, ccwStray), delta, joinType, EndType.Polygon));
			}
		}

		// a hole around another group's island is still stray, since none of its
		// vertices is inside an outer
		Path64 farOuter = makeSquare(0, 0, 1000, false);
		Path64 around = makeSquare(2000, 0, 300, true);
		Path64 island = makeSquare(2100, 100, 50, false);
		ClipperOffset co = new ClipperOffset();
		co.addPath(island, JoinType.Round, EndType.Polygon);
		co.addPaths(new Paths64(farOuter, around), JoinType.Round, EndType.Polygon);
		Paths64 solution = new Paths64();
		co.execute(10, solution);
		assertEquals(Clipper.inflatePaths(new Paths64(farOuter, island), 10, JoinType.Round, EndType.Polygon), solution);

		// a hole poking out of its outer still cuts it
		Path64 poking = makeSquare(80, 40, 40, true);
		assertTrue(Clipper.area(Clipper.inflatePaths(new Paths64(outer, poking), 10, JoinType.Miter, EndType.Polygon)) < 120 * 120);

		// round joins keep the loops of its concave corners too, since NonNegativeInput
		// is off by default
		Paths64 rounded = Clipper.inflatePaths(new Paths64(outer, poking), 10, JoinType.Round, EndType.Polygon);
		assertEquals(1, rounded.size());
		assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(new Point64(115, 45), rounded.get(0)));
	}

	@Test
	void TestOffsettingStrayHoleDoesNotOrient() {
		// the stray strip crosses the middle square without enclosing any of its
		// vertices, so it must not decide that the small square inside it is an island
		// rather than the middle square's hole
		Path64 farOuter = makeSquare(5000, 5000, 10000, false);
		Path64 strip = Clipper.makePath(new long[] { -100, 600, 1100, 600, 1100, 400, -100, 400 });
		Path64 middle = makeSquare(0, 0, 1000, false);
		Path64 hole = makeSquare(450, 450, 100, true);

		for (int mirror = 0; mirror < 2; ++mirror) {
			for (double delta : new double[] { 0, 10, -10 }) {
				assertEquals(offsetGroups(Arrays.asList(new Paths64(farOuter), new Paths64(middle), new Paths64(hole)), delta),
						offsetGroups(Arrays.asList(new Paths64(farOuter, strip), new Paths64(middle), new Paths64(hole)), delta));
			}

			for (Path64 path : Arrays.asList(farOuter, strip, middle, hole)) {
				Collections.reverse(path);
			}
		}
	}

	@Test
	void TestOffsettingStrayHoleChain() {
		// each strip is stray only once the hole beside the previous strip is known to
		// be a hole, so the whole chain must settle, however long
		for (boolean mirror : new boolean[] { false, true }) {
			List<Paths64> withStrips = new ArrayList<>();
			List<Paths64> withoutStrips = new ArrayList<>();
			Path64 farOuter = makeSquare(-300000000, -50000000, 100000000, mirror);
			withStrips.add(new Paths64(farOuter));
			withoutStrips.add(new Paths64(farOuter));
			int stripGroup = 0;
			long size = 10000000;

			for (long i = 1; i <= 6; ++i, size /= 10) {
				final long x = i * 300000000;
				Path64 strip = Clipper.makePath(new long[] { x - size * 6 / 10, -size / 10, x + size * 6 / 10, -size / 10, x + size * 6 / 10, size / 10,
						x - size * 6 / 10, size / 10 });
				if (!mirror) {
					Collections.reverse(strip);
				}

				Path64 small = makeSquare(x - size / 20, -size / 20, size / 10, !mirror);
				Path64 middle = makeSquare(x - size / 2, -size / 2, size, mirror);
				// the strip sits in the group of the previous level's small square
				withStrips.get(stripGroup).add(strip);
				stripGroup = withStrips.size();
				withStrips.add(new Paths64(small));
				withStrips.add(new Paths64(middle));
				withoutStrips.add(new Paths64(small));
				withoutStrips.add(new Paths64(middle));
			}

			for (double delta : new double[] { 0, 10, -10 }) {
				assertEquals(offsetGroups(withoutStrips, delta), offsetGroups(withStrips, delta));
			}
		}
	}

	@Test
	void TestOffsettingHoleSizesCompareExactly() {
		// area() rounds both of these, and a hole compared as larger than its outer was
		// dropped as stray
		Path64 farOuter = makeSquare(-300000000, -300000000, 200000000, false);
		Path64 outer = Clipper.makePath(new long[] { 7786030, 124989629, 13919251, 42104456, 167208900, 68570499, 199121929, 96243643, 185340413, 198615010,
				66854563, 174207781 });
		Path64 coincident = Clipper.reversePath(outer);

		// a thin outer and a thin hole strictly inside it, whose areas are exactly 36
		// and 16
		Path64 thinOuter = Clipper.makePath(new long[] { -310414360, -251832566, 13677104, 72258904, 337768562, 396350368, 13677098, 72258898 });
		Path64 thinHole = Clipper.makePath(new long[] { 13677099, 72258899, 229738075, 288319879, 13677103, 72258903, -202383873, -143802077 });
		Path64 smallOuter = makeSquare(-1000000, -1000000, 100000, false);

		for (double delta : new double[] { 0, 10, -10 }) {
			assertEquals(offsetGroups(Arrays.asList(new Paths64(farOuter), new Paths64(outer, coincident)), delta),
					offsetGroups(Arrays.asList(new Paths64(farOuter, outer, coincident)), delta));
			assertEquals(offsetGroups(Arrays.asList(new Paths64(smallOuter), new Paths64(thinOuter, thinHole)), delta),
					offsetGroups(Arrays.asList(new Paths64(smallOuter, thinOuter, thinHole)), delta));
		}
	}

	@Test
	void TestOffsettingZeroDeltaNormalizes() {
		// a zero delta is insignificant like any other below half a unit, so it
		// normalizes the winding too
		Paths64 square = new Paths64(makeSquare(0, 0, 100, true));
		Paths64 solution = Clipper.inflatePaths(square, 0, JoinType.Miter, EndType.Polygon);
		assertEquals(Clipper.inflatePaths(square, 0.3, JoinType.Miter, EndType.Polygon), solution);
		assertEquals(100 * 100, Clipper.area(solution));

		PathsD squareD = new PathsD();
		squareD.add(Clipper.makePath(new double[] { 0, 0, 0, 1, 1, 1, 1, 0 }));
		PathsD solutionD = Clipper.inflatePaths(squareD, 0, JoinType.Miter, EndType.Polygon, 2, 0, 2);
		assertEquals(Clipper.inflatePaths(squareD, 0.003, JoinType.Miter, EndType.Polygon, 2, 0, 2), solutionD);
		assertEquals(1, Clipper.area(solutionD), 1e-15);
	}

	private static Path64 makeSquare(long left, long top, long size, boolean clockwise) {
		Path64 result = Clipper.makePath(new long[] { left, top, left + size, top, left + size, top + size, left, top + size });
		if (clockwise) {
			Collections.reverse(result);
		}
		return result;
	}

	private static List<Double> sortedAreas(Paths64 paths) {
		List<Double> result = new ArrayList<>();
		for (Path64 path : paths) {
			result.add(Clipper.area(path));
		}
		Collections.sort(result);
		return result;
	}

	/**
	 * Offsets every path as a group of its own.
	 */
	private static List<Double> offsetAreas(Paths64 groups, double delta) {
		ClipperOffset co = new ClipperOffset();
		for (Path64 path : groups) {
			co.addPath(path, JoinType.Round, EndType.Polygon);
		}
		Paths64 solution = new Paths64();
		co.execute(delta, solution);
		return sortedAreas(solution);
	}

	/**
	 * Offsets all the paths as one group.
	 */
	private static List<Double> oneGroupAreas(Paths64 paths, double delta) {
		return sortedAreas(Clipper.inflatePaths(paths, delta, JoinType.Round, EndType.Polygon));
	}

	private static Paths64 offsetGroups(List<Paths64> groups, double delta) {
		ClipperOffset co = new ClipperOffset();
		for (Paths64 group : groups) {
			co.addPaths(group, JoinType.Miter, EndType.Polygon);
		}
		Paths64 solution = new Paths64();
		co.execute(delta, solution);
		return solution;
	}

}
