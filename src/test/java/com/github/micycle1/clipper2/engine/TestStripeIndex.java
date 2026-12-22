package com.github.micycle1.clipper2.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import com.github.micycle1.clipper2.ClipperFileIO;
import com.github.micycle1.clipper2.ClipperFileIO.TestCase;
import com.github.micycle1.clipper2.core.ClipType;
import com.github.micycle1.clipper2.core.FillRule;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.engine.ClipperBase.OutPt;

class TestStripeIndex {

	/** Forces brute-force point-in-polygon tests */
	private static final int NEVER_INDEX = Integer.MAX_VALUE;

	private static Path64 makeSquare(long size) {
		return new Path64(new Point64(0, 0), new Point64(size, 0), new Point64(size, size), new Point64(0, size));
	}

	/**
	 * Makes a many-edged ring so the index spans several stripes.
	 */
	private static Path64 makeCircle(long r, int n) {
		Path64 p = new Path64(n);
		for (int i = 0; i < n; ++i) {
			final double a = 2.0 * Math.PI * i / n;
			p.add(new Point64(Math.round(r * Math.cos(a)), Math.round(r * Math.sin(a))));
		}
		return p;
	}

	/**
	 * Makes a closed OutPt ring for exercising {@link StripeIndex#fromRing}.
	 */
	private static OutPt makeRing(Path64 path) {
		OutPt head = null;
		OutPt tail = null;
		for (Point64 pt : path) {
			OutPt op = new OutPt(pt, null);
			if (head == null) {
				head = op;
			} else {
				tail.next = op;
				op.prev = tail;
			}
			tail = op;
		}
		tail.next = head;
		head.prev = tail;
		return head;
	}

	/**
	 * Independent ground truth for "pt on boundary", so that tests can assert exact
	 * equality off-boundary rather than skipping every IsOn (which would mask a
	 * spurious IsOn).
	 */
	private static boolean isOnAnySegment(Path64 poly, Point64 pt) {
		for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
			Point64 a = poly.get(j);
			Point64 b = poly.get(i);
			if (InternalClipper.crossProductSign(a, b, pt) != 0) {
				continue;
			}
			if (pt.x >= Math.min(a.x, b.x) && pt.x <= Math.max(a.x, b.x) && pt.y >= Math.min(a.y, b.y) && pt.y <= Math.max(a.y, b.y)) {
				return true;
			}
		}
		return false;
	}

	private static void assertMatchesBruteForce(StripeIndex index, Path64 poly, Point64 pt) {
		PointInPolygonResult expected = isOnAnySegment(poly, pt) ? PointInPolygonResult.IsOn : InternalClipper.pointInPolygon(pt, poly);
		assertEquals(expected, index.pointInPolygon(pt), () -> "mismatch at " + pt);
	}

	/**
	 * Deterministic LCG so the fuzz is reproducible.
	 */
	private static class Lcg {

		private long state;

		Lcg(long seed) {
			state = seed;
		}

		long next(long lo, long hi) {
			state = state * 6364136223846793005L + 1442695040888963407L;
			return lo + (state >>> 33) % (hi - lo + 1);
		}
	}

	@Test
	void testInsidePoint() {
		StripeIndex index = StripeIndex.fromPath(makeSquare(100));

		assertEquals(PointInPolygonResult.IsInside, index.pointInPolygon(new Point64(50, 50)));
	}

	@Test
	void testOutsidePoint() {
		StripeIndex index = StripeIndex.fromPath(makeSquare(100));

		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(150, 50)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(-10, 50)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(50, 200)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(50, -5)));
	}

	@Test
	void testOnEdge() {
		StripeIndex index = StripeIndex.fromPath(makeSquare(100));

		assertEquals(PointInPolygonResult.IsOn, index.pointInPolygon(new Point64(50, 0))); // bottom (horizontal) edge
		assertEquals(PointInPolygonResult.IsOn, index.pointInPolygon(new Point64(100, 50))); // right (vertical) edge
	}

	@Test
	void testOnVertex() {
		StripeIndex index = StripeIndex.fromPath(makeSquare(100));

		assertEquals(PointInPolygonResult.IsOn, index.pointInPolygon(new Point64(0, 0)));
		assertEquals(PointInPolygonResult.IsOn, index.pointInPolygon(new Point64(100, 100)));
	}

	@Test
	void testCollinearExtensionIsNotOn() {
		// Points on an edge's infinite line but off the segment must not read IsOn,
		// even when they share that edge's stripe.
		StripeIndex index = StripeIndex.fromPath(makeSquare(100));

		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(200, 0)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(-50, 0)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(100, 200))); // above right edge line
	}

	@Test
	void testMatchesBruteForceOnConcavePolygon() {
		// A concave "C" shape exercises the parity logic on a non-convex ring.
		Path64 poly = new Path64(new Point64(0, 0), new Point64(100, 0), new Point64(100, 30), new Point64(30, 30), new Point64(30, 70), new Point64(100, 70),
				new Point64(100, 100), new Point64(0, 100));
		StripeIndex index = StripeIndex.fromPath(poly);

		for (long y = -5; y <= 105; y += 3) {
			for (long x = -5; x <= 105; x += 3) {
				assertMatchesBruteForce(index, poly, new Point64(x, y));
			}
		}
	}

	@Test
	void testDegeneratePathsAreOutside() {
		StripeIndex empty = StripeIndex.fromPath(new Path64());
		assertTrue(empty.isEmpty());
		assertEquals(PointInPolygonResult.IsOutside, empty.pointInPolygon(new Point64(0, 0)));

		StripeIndex segment = StripeIndex.fromPath(new Path64(new Point64(0, 0), new Point64(10, 0)));
		assertEquals(PointInPolygonResult.IsOutside, segment.pointInPolygon(new Point64(5, 0)));
	}

	@Test
	void testMultiStripeMatchesBruteForce() {
		Path64 poly = makeCircle(10000, 256);
		assertTrue(poly.size() > 64); // ensures sqrt(edges) yields several stripes
		StripeIndex index = StripeIndex.fromPath(poly);

		Lcg rng = new Lcg(0x9E3779B97F4A7C15L);
		int checked = 0;

		for (int i = 0; i < 20000; ++i) {
			Point64 pt = new Point64(rng.next(-10200, 10200), rng.next(-10200, 10200));
			assertMatchesBruteForce(index, poly, pt);
			if (!isOnAnySegment(poly, pt)) {
				++checked;
			}
		}

		assertTrue(checked > 1000); // sanity: the loop actually exercised non-boundary points
	}

	@Test
	void testAllHorizontalRingHasNoInterior() {
		// A zero-height ring is declined, so points on it are outside as
		// pointInOpPolygon says.
		StripeIndex index = StripeIndex.fromPath(new Path64(new Point64(0, 10), new Point64(50, 10), new Point64(100, 10)));

		assertTrue(index.isEmpty());
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(50, 10)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(0, 10)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(50, 0)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(50, 20)));
		assertEquals(PointInPolygonResult.IsOutside, index.pointInPolygon(new Point64(200, 10)));
	}

	@Test
	void testBoundaryRowPointsMatchBruteForce() {
		// Points on the min y, max y and vertex rows stress half-open parity and
		// clamping.
		Path64 poly = new Path64(new Point64(0, 0), new Point64(100, 0), new Point64(60, 50), new Point64(100, 100), new Point64(0, 100), new Point64(40, 50));
		StripeIndex index = StripeIndex.fromPath(poly);

		for (long y : new long[] { 0, 50, 100 }) {
			for (long x = -10; x <= 110; ++x) {
				assertMatchesBruteForce(index, poly, new Point64(x, y));
			}
		}
	}

	@Test
	void testFromRingMatchesFromPath() {
		Path64 poly = makeCircle(5000, 97); // odd count, ensures distinct edges
		StripeIndex fromPath = StripeIndex.fromPath(poly);
		StripeIndex fromRing = StripeIndex.fromRing(makeRing(poly));

		assertEquals(fromPath.edgeCount(), fromRing.edgeCount());

		Lcg rng = new Lcg(0xD1B54A32D192ED03L);

		for (int i = 0; i < 5000; ++i) {
			Point64 pt = new Point64(rng.next(-5200, 5200), rng.next(-5200, 5200));
			assertEquals(fromPath.pointInPolygon(pt), fromRing.pointInPolygon(pt), () -> "ring vs path mismatch at " + pt);
		}
	}

	@Test
	void testAdversarialCombRingDeclinesIndexing() {
		// Tall zigzag where every edge spans the full Y range, so each lands in every
		// stripe. The index declines it (leaves itself empty) rather than lose to brute
		// force.
		final long height = 100000;
		Path64 comb = new Path64();
		for (int i = 0; i < 200; ++i) {
			comb.add(new Point64(i, (i & 1) != 0 ? height : 0));
		}

		assertTrue(StripeIndex.fromPath(comb).isEmpty());
	}

	/**
	 * FNV-1a hash of coordinates so the signature distinguishes same-size,
	 * different geometry.
	 */
	private static long hashPolygon(Path64 poly) {
		long h = 1469598103934665603L;
		for (Point64 pt : poly) {
			h = (h ^ pt.x) * 1099511628211L;
			h = (h ^ pt.y) * 1099511628211L;
		}
		return h;
	}

	/**
	 * Depth-first PolyTree signature (level, hole flag, vertex count, coord hash
	 * per node).
	 */
	private static void serializeTree(PolyPath64 node, StringBuilder out) {
		for (int i = 0; i < node.getCount(); ++i) {
			PolyPath64 c = node.get(i);
			out.append(c.getLevel()).append(c.getIsHole() ? 'H' : 'S').append(c.getPolygon().size());
			out.append(':').append(Long.toHexString(hashPolygon(c.getPolygon()))).append(';');
			serializeTree(c, out);
		}
	}

	private static String treeSignature(PolyPath64 tree) {
		StringBuilder sb = new StringBuilder();
		serializeTree(tree, sb);
		return sb.toString();
	}

	private static PolyTree64 executeTree(Paths64 subj, Paths64 clip, ClipType clipType, FillRule fillRule, int threshold) {
		Clipper64 clipper = new Clipper64();
		clipper.setPipIndexThreshold(threshold);
		clipper.addSubject(subj);
		clipper.addClip(clip);
		PolyTree64 tree = new PolyTree64();
		clipper.execute(clipType, fillRule, tree, new Paths64());
		return tree;
	}

	@Test
	void testNestedPolyTreeIdenticalWithAndWithoutIndex() {
		// Concentric circles nest as alternating solids and holes, exercising the owner
		// determination the index accelerates.
		Paths64 subject = new Paths64(makeCircle(10000, 220), makeCircle(7500, 200), makeCircle(5000, 180), makeCircle(2500, 160));

		String brute = treeSignature(executeTree(subject, new Paths64(), ClipType.Union, FillRule.EvenOdd, NEVER_INDEX));
		String indexed = treeSignature(executeTree(subject, new Paths64(), ClipType.Union, FillRule.EvenOdd, 1)); // force stripe index

		assertTrue(brute.indexOf('H') >= 0); // sanity: the tree really nests
		assertEquals(brute, indexed);
	}

	private static class TreeStats {

		int maxChildren = 0;
		int holes = 0;

		TreeStats(PolyPath64 tree) {
			gather(tree);
		}

		private void gather(PolyPath64 node) {
			maxChildren = Math.max(maxChildren, node.getCount());
			for (int i = 0; i < node.getCount(); ++i) {
				PolyPath64 c = node.get(i);
				if (c.getIsHole()) {
					++holes;
				}
				gather(c);
			}
		}
	}

	// Real-world stress cases exercise nesting where one parent owns >1000 children.

	@Test
	void testSubtractTreeIdenticalWithAndWithoutIndex() throws IOException {
		TestCase test = ClipperFileIO.loadTestCases("clipper_subtract.txt").get(0);
		assertEquals(ClipType.Difference, test.clipType());

		PolyTree64 bruteTree = executeTree(test.subj(), test.clip(), test.clipType(), test.fillRule(), NEVER_INDEX);
		TreeStats stats = new TreeStats(bruteTree);
		assertTrue(stats.maxChildren > 1000); // confirms heavy single-parent nesting
		assertTrue(stats.holes > 0);

		String brute = treeSignature(bruteTree);
		String indexed = treeSignature(executeTree(test.subj(), test.clip(), test.clipType(), test.fillRule(), 1));
		assertFalse(brute.isEmpty());
		assertEquals(brute, indexed);
	}

	@Test
	void testInflateUnionTreeIdenticalWithAndWithoutIndex() throws IOException {
		// The file is an OFFSET case; union its subjects to exercise nesting.
		TestCase test = ClipperFileIO.loadTestCases("clipper_inflate.txt").get(0);
		assertEquals(ClipType.NoClip, test.clipType());

		PolyTree64 bruteTree = executeTree(test.subj(), new Paths64(), ClipType.Union, FillRule.NonZero, NEVER_INDEX);
		TreeStats stats = new TreeStats(bruteTree);
		assertTrue(stats.maxChildren > 500); // confirms substantial single-parent nesting
		assertTrue(stats.holes > 0);

		String brute = treeSignature(bruteTree);
		// Validate the production default threshold; subtract case covers threshold 1.
		String indexed = treeSignature(executeTree(test.subj(), new Paths64(), ClipType.Union, FillRule.NonZero, 64));
		assertFalse(brute.isEmpty());
		assertEquals(brute, indexed);
	}

}
