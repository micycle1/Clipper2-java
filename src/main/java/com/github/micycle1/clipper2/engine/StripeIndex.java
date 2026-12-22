package com.github.micycle1.clipper2.engine;

import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.engine.ClipperBase.OutPt;

/**
 * Buckets a ring's edges into horizontal Y stripes so that a point-in-polygon
 * query only scans the stripe spanning pt.y (~O(sqrt n) vs O(n)). After KiCad's
 * POLY_YSTRIPES_INDEX.
 */
final class StripeIndex {

	private static final int MAX_STRIPES = 65536;

	private long[] edges; // ax, ay, bx, by of each edge
	private int edgeCount;
	private int[] stripeStarts; // where each stripe's edges start in stripeEdges
	private int[] stripeEdges;
	private long yMin;
	private long stripeHeight = 1;
	private int stripeCount = 1;

	private StripeIndex(int capacity) {
		edges = new long[capacity * 4];
	}

	static StripeIndex fromPath(Path64 path) {
		final int cnt = path.size();
		if (cnt < 3) {
			return new StripeIndex(0);
		}
		StripeIndex result = new StripeIndex(cnt);
		Point64 prev = path.get(cnt - 1);
		for (Point64 pt : path) {
			result.addEdge(prev, pt);
			prev = pt;
		}
		result.build();
		return result;
	}

	static StripeIndex fromRing(OutPt op) {
		if (op == null || op.next == op || op.prev == op.next) {
			return new StripeIndex(0);
		}
		int cnt = 0;
		OutPt op2 = op;
		do {
			cnt++;
			op2 = op2.next;
		} while (op2 != op);

		StripeIndex result = new StripeIndex(cnt);
		do {
			result.addEdge(op2.pt, op2.next.pt);
			op2 = op2.next;
		} while (op2 != op);
		result.build();
		return result;
	}

	int edgeCount() {
		return edgeCount;
	}

	/**
	 * Returns true when the ring has no edges, or when the index has declined it (see
	 * {@link #build()}) and callers must use a brute-force test instead.
	 */
	boolean isEmpty() {
		return edgeCount == 0;
	}

	private void addEdge(Point64 a, Point64 b) {
		if (a.x == b.x && a.y == b.y) {
			return;
		}
		int i = edgeCount++ * 4;
		edges[i] = a.x;
		edges[i + 1] = a.y;
		edges[i + 2] = b.x;
		edges[i + 3] = b.y;
	}

	private int yToStripe(long y) {
		long s = (y - yMin) / stripeHeight;
		if (s < 0) {
			return 0;
		}
		return s >= stripeCount ? stripeCount - 1 : (int) s;
	}

	private int minStripe(int edge) {
		return yToStripe(Math.min(edges[edge * 4 + 1], edges[edge * 4 + 3]));
	}

	private int maxStripe(int edge) {
		return yToStripe(Math.max(edges[edge * 4 + 1], edges[edge * 4 + 3]));
	}

	private void decline() {
		edgeCount = 0;
		edges = null;
	}

	private void build() {
		if (edgeCount == 0) {
			return;
		}

		yMin = Long.MAX_VALUE;
		long yMax = Long.MIN_VALUE;
		for (int i = 0; i < edgeCount; i++) {
			yMin = Math.min(yMin, Math.min(edges[i * 4 + 1], edges[i * 4 + 3]));
			yMax = Math.max(yMax, Math.max(edges[i * 4 + 1], edges[i * 4 + 3]));
		}

		// Brute force calls every point outside a zero-height ring, even one on the
		// ring, so decline it rather than answer IsOn.
		if (yMax == yMin) {
			decline();
			return;
		}

		stripeCount = Math.min(MAX_STRIPES, Math.max(1, (int) Math.sqrt(edgeCount)));
		stripeHeight = (yMax - yMin + stripeCount - 1) / stripeCount;

		// Decline rings whose edges each span many stripes (tall "comb" edges); indexing
		// loses to brute force there.
		final int[] starts = new int[stripeCount + 1];
		long totalRefs = 0;
		for (int i = 0; i < edgeCount; i++) {
			totalRefs += maxStripe(i) - minStripe(i) + 1;
		}
		if (totalRefs > edgeCount * 8L) {
			decline();
			return;
		}

		for (int i = 0; i < edgeCount; i++) {
			for (int s = minStripe(i), sMax = maxStripe(i); s <= sMax; s++) {
				starts[s + 1]++;
			}
		}
		for (int s = 0; s < stripeCount; s++) {
			starts[s + 1] += starts[s];
		}

		final int[] next = starts.clone();
		stripeEdges = new int[(int) totalRefs];
		for (int i = 0; i < edgeCount; i++) {
			for (int s = minStripe(i), sMax = maxStripe(i); s <= sMax; s++) {
				stripeEdges[next[s]++] = i;
			}
		}
		stripeStarts = starts;
	}

	PointInPolygonResult pointInPolygon(Point64 pt) {
		if (edgeCount == 0) {
			return PointInPolygonResult.IsOutside;
		}

		final int stripe = yToStripe(pt.y);
		boolean inside = false;

		for (int i = stripeStarts[stripe]; i < stripeStarts[stripe + 1]; i++) {
			final int e = stripeEdges[i] * 4;
			final long ax = edges[e], ay = edges[e + 1], bx = edges[e + 2], by = edges[e + 3];

			// skip edges that cannot meet the rightward ray
			if ((ay < pt.y && by < pt.y) || (ay > pt.y && by > pt.y) || (ax < pt.x && bx < pt.x)) {
				continue;
			}

			final int cross = InternalClipper.crossProductSign(ax, ay, bx, by, pt.x, pt.y);

			// The skip above already bounds pt.y and the upper x, so on-segment needs only
			// the lower x.
			if (cross == 0 && pt.x >= Math.min(ax, bx)) {
				return PointInPolygonResult.IsOn;
			}

			// half-open crossing so horizontal edges never affect parity (IsOn only)
			if ((ay > pt.y) != (by > pt.y) && (by > pt.y ? cross > 0 : cross < 0)) {
				inside = !inside;
			}
		}

		return inside ? PointInPolygonResult.IsInside : PointInPolygonResult.IsOutside;
	}

}
