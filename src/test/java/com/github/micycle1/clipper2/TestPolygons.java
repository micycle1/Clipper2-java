package com.github.micycle1.clipper2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.ClipperFileIO.TestCase;
import com.github.micycle1.clipper2.core.ClipType;
import com.github.micycle1.clipper2.core.FillRule;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.engine.Clipper64;
import com.github.micycle1.clipper2.engine.PointInPolygonResult;
import com.github.micycle1.clipper2.engine.PolyTree64;

class TestPolygons {

	private static final Stream<Arguments> testCases() throws IOException {
		return ClipperFileIO.loadTestCases("Polygons.txt").stream().map(t -> Arguments.of(t, t.testNum(), t.clipType(), t.fillRule()));
	}

	@MethodSource("testCases")
	@ParameterizedTest(name = "{1}: {2} {3}")
	final void RunPolygonsTestCase(TestCase test, int testNum, Object o, Object o1) {
		// check Paths64 solutions
		Clipper64 c64 = new Clipper64();
		Paths64 solution = new Paths64();
		Paths64 solution_open = new Paths64();

		c64.addSubject(test.subj());
		c64.addOpenSubject(test.subj_open());
		c64.addClip(test.clip());
		c64.execute(test.clipType(), test.fillRule(), solution, solution_open);

		int measuredCount = solution.size() + solution_open.size();
		long measuredArea = (long) Clipper.area(solution);

		// check the polytree variant too
		Clipper64 clipperPolytree = new Clipper64();
		PolyTree64 solutionPolytree = new PolyTree64();
		Paths64 solutionPolytreeOpen = new Paths64();

		clipperPolytree.addSubject(test.subj());
		clipperPolytree.addOpenSubject(test.subj_open());
		clipperPolytree.addClip(test.clip());
		clipperPolytree.execute(test.clipType(), test.fillRule(), solutionPolytree, solutionPolytreeOpen);

		int measuredCountPolytree = Clipper.polyTreeToPaths64(solutionPolytree).size();
		long measuredAreaPolytree = (long) solutionPolytree.area();

		// check polygon counts
		int storedCount = test.count();
		if (storedCount > 0) {
			int countDiff = Math.abs(storedCount - measuredCount);
			assertTrue(countDiff <= countTolerance(testNum), "Diff=" + countDiff);
		}

		// check polygon areas
		long storedArea = test.area();
		if (storedArea > 0) {
			long areaDiff = Math.abs(storedArea - measuredArea);
			assertTrue(areaDiff <= areaTolerance(testNum) * measuredArea, "Diff=" + areaDiff + ", area=" + measuredArea);
		}

		assertEquals(measuredCount, measuredCountPolytree);
		assertEquals(measuredArea, measuredAreaPolytree);
	}

	private static int countTolerance(int testNum) {
		if (Arrays.asList(120, 121, 130, 138, 140, 148, 163, 165, 166, 167, 168, 172, 173, 175, 178, 180).contains(testNum)) {
			return 5;
		} else if (testNum == 126) {
			return 3;
		} else if (Arrays.asList(16, 27, 181).contains(testNum)) {
			return 2;
		} else if (testNum >= 120 && testNum <= 184) {
			return 2;
		} else if (Arrays.asList(23, 45, 87, 102, 111, 113, 191).contains(testNum)) {
			return 1;
		} else {
			return 0;
		}
	}

	/** As a fraction of the measured area */
	private static double areaTolerance(int testNum) {
		if (Arrays.asList(19, 22, 23, 24).contains(testNum)) {
			return 0.5;
		} else if (testNum == 193) {
			return 0.2;
		} else if (testNum == 63) {
			return 0.1;
		} else if (testNum == 16) {
			return 0.075;
		} else if (testNum == 26) {
			return 0.05;
		} else if (Arrays.asList(15, 52, 53, 54, 59, 60, 64, 66, 117, 119, 184).contains(testNum)) {
			return 0.02;
		} else {
			return 0.01;
		}
	}

	@Test
	void TestDifferenceClampsIntersectionToSegment() {
		// the lines of two edges cross just beyond the subject vertex at 6,6
		Paths64 subject = new Paths64(Clipper.makePath(new long[] { 6, 6, 8, 2, 2, 12, 3, 7, 12, 4 }));
		Paths64 clip = new Paths64(Clipper.makePath(new long[] { 10, 3, 7, 12, 3, 1, 2, 11, 11, 2, 1, 8 }));
		Paths64 solution = Clipper.difference(subject, clip, FillRule.EvenOdd);

		for (Path64 path : solution) {
			assertTrue(Clipper.isPositive(path));
		}
	}

	@Test
	void TestUnionKeepsIntersectionInScanbeam() {
		// the clip edge leaving -28785,-61 starts almost on the subject's flat edge, so
		// their intersection is computed just below the scanbeam, and clamping it used
		// to leave it 6 units before that vertex
		Paths64 subject = new Paths64(Clipper.makePath(new long[] { -69425, 73, -33569, -35, -24000, -87 }));
		Paths64 clip = new Paths64(Clipper.makePath(new long[] { -3862, 183, -33569, -35, -28785, -61, -26393, -75, -24000, -87 }));
		Paths64 solution = Clipper.union(subject, clip, FillRule.EvenOdd);

		assertEquals(1, solution.size());
		assertEquals(4, solution.get(0).size());
		assertEquals(2230933, Clipper.area(solution));
	}

	@Test
	void TestCollinearOnMacOs() { // #777
		Paths64 subject = new Paths64();
		subject.add(Clipper.makePath(new long[] { 0, -453054451, 0, -433253797, -455550000, 0 }));
		subject.add(Clipper.makePath(new long[] { 0, -433253797, 0, 0, -455550000, 0 }));
		Clipper64 clipper = new Clipper64();
		clipper.setPreserveCollinear(false);
		clipper.addSubject(subject);
		Paths64 solution = new Paths64();
		clipper.execute(ClipType.Union, FillRule.NonZero, solution);
		assertEquals(1, solution.size());
		assertEquals(3, solution.get(0).size());
		assertEquals(Clipper.isPositive(subject.get(0)), Clipper.isPositive(solution.get(0)));
	}

	@Test
	void TestXorDivergingSharedEdges() { // PolyClipping/Clipper2#13
		// the paths share edges that diverge at 33889,18931 by less than half a unit
		// for several scanbeams
		Paths64 subject = new Paths64(Clipper.makePath(new long[] {
				97513, 3213, 97542, 3449, 97548, 169199, 97559, 169465, 97626, 170263, 97663, 170547, 97747, 170984, 97915, 171671, 97999, 171956,
				98156, 172387, 98420, 173010, 98536, 173254, 98766, 173674, 99129, 174259, 99290, 174494, 99585, 174873, 100292, 175675,
				133417, 208800, 133586, 209021, 133442, 209203, 129002, 213655, 128782, 213824, 128600, 213682, 7772, 92854, 7604, 92634, 7752, 92446,
				13507, 86686, 13738, 86509, 14008, 86472, 26760, 86465, 27036, 86453, 27811, 86385, 28080, 86349, 28535, 86262, 29186, 86101,
				29446, 86025, 29917, 85856, 30530, 85596, 30783, 85475, 31229, 85228, 31842, 84841, 32182, 84600, 32810, 84072, 33032, 83862,
				33342, 83530, 33958, 82797, 34128, 82575, 34408, 82159, 34675, 81711, 34805, 81471, 35000, 81054, 35259, 80418, 35352, 80157,
				35483, 79709, 35634, 79071, 35688, 78786, 35750, 78289, 35820, 77190, 35816, 24593, 35807, 24353, 35739, 23457, 35684, 23032,
				35633, 22770, 35468, 22076, 35370, 21745, 35176, 21200, 35042, 20881, 34747, 20272, 34566, 19941, 34037, 19135, 33889, 18931,
				33621, 18600, 32723, 17588, 32698, 3608, 32710, 3376, 32737, 3177, 97246, 3177 }));
		Paths64 clip = new Paths64(Clipper.makePath(new long[] {
				97512, 3212, 97542, 3449, 97548, 169199, 97559, 169465, 97626, 170263, 97663, 170547, 97747, 170984, 97915, 171671, 97999, 171956,
				98156, 172387, 98420, 173010, 98536, 173254, 98766, 173674, 99129, 174259, 99290, 174494, 99585, 174873, 100292, 175675,
				133417, 208800, 133586, 209021, 133442, 209203, 129002, 213655, 128782, 213824, 128600, 213682, 7772, 92854, 7604, 92634, 7752, 92446,
				13507, 86686, 13738, 86509, 14008, 86472, 26760, 86465, 27036, 86453, 27811, 86385, 28080, 86349, 28535, 86262, 29186, 86101,
				29446, 86025, 29917, 85856, 30530, 85596, 30783, 85475, 31229, 85228, 31842, 84841, 32182, 84600, 32810, 84072, 33032, 83862,
				33342, 83530, 33958, 82797, 34128, 82575, 34408, 82159, 34675, 81711, 34805, 81471, 35000, 81054, 35259, 80418, 35352, 80157,
				35483, 79709, 35634, 79071, 35688, 78786, 35750, 78289, 35820, 77190, 35816, 24593, 35807, 24353, 35739, 23457, 35684, 23032,
				35633, 22770, 35468, 22076, 35370, 21745, 35176, 21200, 35042, 20881, 34747, 20272, 34566, 19941, 34037, 19135, 33889, 18931,
				33622, 18601, 33118, 18033, 33040, 17609, 33017, 3570, 33032, 3337, 33058, 3177, 97246, 3177 }));

		Paths64 solution = Clipper.xor(subject, clip, FillRule.EvenOdd);
		Paths64 swapped = Clipper.xor(clip, subject, FillRule.EvenOdd);
		assertFalse(solution.isEmpty());
		assertFalse(swapped.isEmpty());

		for (Path64 path : solution) {
			assertTrue(Clipper.isPositive(path));
		}
		for (Path64 path : swapped) {
			assertTrue(Clipper.isPositive(path));
		}

		assertEquals(Clipper.area(swapped), Clipper.area(solution));
	}

	@Test
	void TestDifferenceRoundsIntersections() { // PolyClipping/Clipper2#13
		// the exact difference has an area of 3.27; truncating its intersection points
		// reversed the only contour to an area of -3.5
		Paths64 subject = new Paths64(Clipper.makePath(new long[] { 0, 10, 5, 2, 7, 1 }));
		Paths64 clip = new Paths64(Clipper.makePath(new long[] { 3, 6, 6, 1, 11, 11 }));
		Paths64 solution = Clipper.difference(subject, clip, FillRule.NonZero);

		assertEquals(1, solution.size());
		assertTrue(Clipper.isPositive(solution.get(0)));
		assertEquals(3.27, Clipper.area(solution), 1.0);
	}

	@Test
	void TestIntersectPointRoundsHalfToEven() {
		// both exact intersections have a coordinate of -100.5
		Point64 ip = new Point64();
		assertTrue(InternalClipper.getLineIntersectPt(new Point64(-207, -383), new Point64(350, 194), new Point64(347, 193), new Point64(-206, -384), ip));
		assertEquals(new Point64(66, -100), ip);
		assertTrue(InternalClipper.getLineIntersectPt(new Point64(-383, -207), new Point64(194, 350), new Point64(193, 347), new Point64(-384, -206), ip));
		assertEquals(new Point64(-100, 66), ip);
	}

	@Test
	void TestReusedClipperMatchesFreshClipper() throws IOException {
		// a clipper's working objects are released after each execute(), so executing
		// again on the same clipper must give the same results
		for (TestCase test : ClipperFileIO.loadTestCases("Polygons.txt").subList(0, 100)) {
			Clipper64 reused = new Clipper64();
			reused.addSubject(test.subj());
			reused.addOpenSubject(test.subj_open());
			reused.addClip(test.clip());

			for (ClipType clipType : new ClipType[] { ClipType.Intersection, ClipType.Union, ClipType.Difference, ClipType.Xor }) {
				final String message = "in test " + test.testNum() + " " + clipType;
				Clipper64 fresh = new Clipper64();
				fresh.addSubject(test.subj());
				fresh.addOpenSubject(test.subj_open());
				fresh.addClip(test.clip());
				Clipper64 freshTree = new Clipper64();
				freshTree.addSubject(test.subj());
				freshTree.addOpenSubject(test.subj_open());
				freshTree.addClip(test.clip());

				Paths64 closed = new Paths64(), open = new Paths64();
				Paths64 freshClosed = new Paths64(), freshOpen = new Paths64();
				reused.execute(clipType, test.fillRule(), closed, open);
				fresh.execute(clipType, test.fillRule(), freshClosed, freshOpen);
				assertEquals(freshClosed, closed, message);
				assertEquals(freshOpen, open, message);

				PolyTree64 tree = new PolyTree64(), freshTreeResult = new PolyTree64();
				reused.execute(clipType, test.fillRule(), tree, open);
				freshTree.execute(clipType, test.fillRule(), freshTreeResult, freshOpen);
				assertEquals(Clipper.polyTreeToPaths64(freshTreeResult), Clipper.polyTreeToPaths64(tree), message);
				assertEquals(freshOpen, open, message);
			}
		}
	}

	@Test
	void TestUnionKeepsHoleBetweenTouchingContours() { // #17
		// the subject's vertex at 8467159,-916142 lies 0.35 units right of the clip's
		// edge, so the output ring passed through it from both sides and crossed itself
		// there. The notch beyond the crossing was discarded as a twist.
		Paths64 subject = new Paths64(Clipper.makePath(new long[] { 9035040, -1518829, 8467159, -916142, 3130000, 0, 3351655, 4512897, 2983653, 4903454,
				-4290000, 1480000, 2860000, -7470000 }));
		Paths64 clip = new Paths64(Clipper.makePath(new long[] { 6864912, 5923282, -155381, 8234882, 9645694, -2166911 }));
		Point64 notch = new Point64(4982938, 1198918);

		Paths64 solution = Clipper.union(subject, clip, FillRule.NonZero);
		assertEquals(2, solution.size());

		for (Path64 path : solution) {
			assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(notch, path));
		}

		assertNotEquals(Clipper.isPositive(solution.get(0)), Clipper.isPositive(solution.get(1)));
	}

	@Test
	void TestDifferenceKeepsCornerWhereRingsJoin() {
		// the edges into 10,6 bound one filled region but belonged to different output
		// rings when they were joined near 14,8, so the ring ran straight from 68,35 to
		// 239,97 and dropped the 634.5 square units between them
		Paths64 subject = new Paths64(Clipper.makePath(new long[] { 239, 97, 10, 6, 148, 76 }),
				Clipper.makePath(new long[] { 93, 48, 86, 44, 0, 3, 19, 17 }));
		Paths64 clip = new Paths64(Clipper.makePath(new long[] { 92, 48, 56, 48, 6, 0 }));
		Paths64 solution = Clipper.difference(subject, clip, FillRule.Negative);

		assertEquals(1, solution.size());
		assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(new Point64(107, 47), solution.get(0)));
	}

	@Test
	void TestUnionKeepsHoleAroundIsland() {
		// the notch of TestUnionKeepsHoleBetweenTouchingContours is again a twisted
		// loop, now with an island inside it, which used to stop the input from proving
		// the notch a hole
		Paths64 subject = new Paths64(
				Clipper.makePath(new long[] { 9035040, -1518829, 8467159, -916142, 3130000, 0, 3351655, 4512897, 2983653, 4903454, -4290000, 1480000,
						2860000, -7470000 }),
				Clipper.makePath(new long[] { 4950453, 1244003, 4855102, 1105348, 4910564, 1067208, 5005915, 1205863 }));
		Paths64 clip = new Paths64(Clipper.makePath(new long[] { 6864912, 5923282, -155381, 8234882, 9645694, -2166911 }));
		Paths64 solution = Clipper.union(subject, clip, FillRule.NonZero);

		assertEquals(0, winding(solution, new Point64(4000000, 1000000)));
		assertEquals(1, winding(solution, new Point64(4930000, 1150000)));
	}

	@Test
	void TestUnionKeepsThinLobe() {
		// the crossing rounds onto a vertex beside it, leaving one lobe a triangle
		// about 140 long and 1.4 wide that two close vertices made look like an
		// artefact
		Paths64 subject = new Paths64(
				Clipper.makePath(new long[] { 4983885, 1171476, 4983984, 1171376, 4983788, 1171580, 4983894, 1171485 }));
		Paths64 solution = Clipper.union(subject, FillRule.NonZero);

		assertEquals(1, winding(solution, new Point64(4983888, 1171474)));
	}

	private static int winding(Paths64 paths, Point64 pt) {
		int result = 0;
		for (Path64 path : paths) {
			if (Clipper.pointInPolygon(pt, path) == PointInPolygonResult.IsInside) {
				result += Clipper.isPositive(path) ? 1 : -1;
			}
		}
		return result;
	}
}
