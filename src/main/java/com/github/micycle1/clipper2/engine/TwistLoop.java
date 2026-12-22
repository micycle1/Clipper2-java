package com.github.micycle1.clipper2.engine;

import java.util.List;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.PointD;

/**
 * The geometry of a triangular loop that rounding may have twisted off a
 * solution ring. See {@link ClipperBase}'s IsTwistARegion.
 */
final class TwistLoop {

	/**
	 * A point nearer than this to an input edge may lie on either side of the
	 * rounded output's boundary.
	 */
	static final double NEAR_DIST = 0.7;
	private static final double NEAR_DIST_SQRD = NEAR_DIST * NEAR_DIST;
	/** Relative to the first corner, doubles below this are precise enough */
	private static final long LOCAL_LIMIT = 1L << 40;
	/** Returned by edgeWinding when there is no answer */
	static final int INVALID = Integer.MIN_VALUE;

	private final Point64[] corners;
	private final Point64 origin;
	private final int orient;
	// a point inside the loop, in half units
	private long qx, qy;
	private int winding;
	// edges outside these bounds can't come within NEAR_DIST of the loop
	private long left, right, top, bottom;

	TwistLoop(Point64 a, Point64 b, Point64 c) {
		corners = new Point64[] { a, b, c };
		origin = a;
		orient = InternalClipper.crossProductSign(a, b, c);
	}

	private static boolean isInRange(Point64 pt) {
		return pt.x <= InternalClipper.MAX_COORD64 && pt.x >= InternalClipper.MIN_COORD64 && pt.y <= InternalClipper.MAX_COORD64
				&& pt.y >= InternalClipper.MIN_COORD64;
	}

	/**
	 * Returns whether the loop is small enough, and within the coordinate range, for
	 * the other methods to be used.
	 */
	boolean isMeasurable() {
		return isInRange(corners[0]) && isInRange(corners[1]) && isInRange(corners[2]) && isLocal(corners[1]) && isLocal(corners[2]);
	}

	/**
	 * Returns whether the loop, which must have two corners within a unit of each
	 * other, has room for a point NEAR_DIST from each of its sides.
	 */
	boolean hasRoomInside() {
		// from the close pair, whose differences are at most 1, the doubled area is exact
		final int k = isReallyClose(corners[0], corners[1]) ? 0 : isReallyClose(corners[1], corners[2]) ? 1 : 2;
		final Point64 a = corners[k], b = corners[(k + 1) % 3], c = corners[(k + 2) % 3];
		final long twiceArea = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
		final double perimeter = Math.sqrt(Clipper.distanceSqr(a, b)) + Math.sqrt(Clipper.distanceSqr(b, c)) + Math.sqrt(Clipper.distanceSqr(c, a));
		return Math.abs(twiceArea) >= NEAR_DIST * perimeter;
	}

	private static boolean isReallyClose(Point64 pt1, Point64 pt2) {
		return Math.abs(pt1.x - pt2.x) < 2 && Math.abs(pt1.y - pt2.y) < 2;
	}

	/**
	 * Finds the loop's inner point, winding and bounds. Returns false when the inner
	 * point falls on the loop itself.
	 */
	boolean init() {
		final Point64 a = corners[0], b = corners[1], c = corners[2];
		// the loop's centroid, rounded to half units
		qx = 2 * a.x + InternalClipper.round(2.0 * (b.x - a.x + c.x - a.x) / 3);
		qy = 2 * a.y + InternalClipper.round(2.0 * (b.y - a.y + c.y - a.y) / 3);

		winding = 0;
		for (int i = 0; i < 3; ++i) {
			final int w = edgeWinding(corners[i], corners[(i + 1) % 3]);
			if (w == INVALID) {
				return false;
			}
			winding += w;
		}

		left = Math.min(a.x, Math.min(b.x, c.x)) - 1;
		right = Math.max(a.x, Math.max(b.x, c.x)) + 1;
		top = Math.min(a.y, Math.min(b.y, c.y)) - 1;
		bottom = Math.max(a.y, Math.max(b.y, c.y)) + 1;
		return true;
	}

	/**
	 * The loop's own winding around its inner point.
	 */
	int getWinding() {
		return winding;
	}

	/**
	 * Returns what edge a->b adds to the winding around the inner point, or INVALID
	 * when that point is on the edge, or when an end is out of range and the doubled
	 * coordinates could overflow.
	 */
	int edgeWinding(Point64 a, Point64 b) {
		if (!isInRange(a) || !isInRange(b)) {
			return INVALID;
		}

		final long ax = 2 * a.x, ay = 2 * a.y, bx = 2 * b.x, by = 2 * b.y;
		if ((ay <= qy) == (by <= qy)) {
			final boolean isOn = ay == qy && (ax == qx || (by == qy && (ax < qx) != (bx < qx)));
			return isOn ? INVALID : 0;
		}

		final int side = InternalClipper.crossProductSign(ax, ay, bx, by, qx, qy);
		if (side == 0) {
			return INVALID;
		}
		return (by > ay) == (side > 0) ? side : 0;
	}

	boolean isLocal(Point64 pt) {
		return Math.abs(pt.x - origin.x) < LOCAL_LIMIT && Math.abs(pt.y - origin.y) < LOCAL_LIMIT;
	}

	private PointD toLocal(Point64 pt) {
		return new PointD((double) (pt.x - origin.x), (double) (pt.y - origin.y));
	}

	private boolean isNear(Point64 pt, Point64 s0, Point64 s1) {
		final PointD p = toLocal(pt);
		final PointD closest = InternalClipper.getClosestPtOnSegment(p, toLocal(s0), toLocal(s1));
		return Clipper.sqr(p.x - closest.x) + Clipper.sqr(p.y - closest.y) < NEAR_DIST_SQRD;
	}

	private boolean isStrictlyInside(Point64 pt) {
		return InternalClipper.crossProductSign(corners[0], corners[1], pt) == orient
				&& InternalClipper.crossProductSign(corners[1], corners[2], pt) == orient
				&& InternalClipper.crossProductSign(corners[2], corners[0], pt) == orient;
	}

	/**
	 * Returns whether pt is inside the loop and at least NEAR_DIST from its sides. A
	 * path or ring only partly this deep still vetoes the loop at its edge with
	 * exactly one deep end.
	 */
	boolean isDeep(Point64 pt) {
		if (pt.x <= left || pt.x >= right || pt.y <= top || pt.y >= bottom || !isStrictlyInside(pt)) {
			return false;
		}
		for (int i = 0; i < 3; ++i) {
			if (Clipper.perpendicDistFromLineSqrd(pt, corners[i], corners[(i + 1) % 3]) < NEAR_DIST_SQRD) {
				return false;
			}
		}
		return true;
	}

	boolean isBoundsNear(Point64 a, Point64 b) {
		return Math.max(a.x, b.x) >= left && Math.min(a.x, b.x) <= right && Math.max(a.y, b.y) >= top && Math.min(a.y, b.y) <= bottom;
	}

	/**
	 * Returns whether segment a-b meets the interior of the loop or runs along part
	 * of one of its sides, by exact separating axes.
	 */
	boolean isEnteredBy(Point64 a, Point64 b) {
		if (a.opEquals(b)) {
			return false;
		}

		boolean alongSide = false, below = false, above = false;
		for (int i = 0; i < 3; ++i) {
			final Point64 c = corners[i], c2 = corners[(i + 1) % 3];
			final int sideA = InternalClipper.crossProductSign(c, c2, a);
			final int sideB = InternalClipper.crossProductSign(c, c2, b);
			if (sideA == 0 && sideB == 0) {
				alongSide = true;
			} else if (sideA != orient && sideB != orient) {
				return false;
			}

			final int side = InternalClipper.crossProductSign(a, b, c);
			below |= side < 0;
			above |= side > 0;
		}
		return alongSide || (below && above);
	}

	/**
	 * The part of the loop beyond u-v from the inner point is its corners there and
	 * a chord that u-v spans when neither end is inside the loop, so it's all near
	 * s0-s1 when they are.
	 */
	boolean isCutNear(Point64 u, Point64 v, Point64 s0, Point64 s1) {
		if (isStrictlyInside(u) || isStrictlyInside(v) || !isNear(u, s0, s1) || !isNear(v, s0, s1)) {
			return false;
		}
		final int qSide = InternalClipper.crossProductSign(2 * u.x, 2 * u.y, 2 * v.x, 2 * v.y, qx, qy);
		for (Point64 c : corners) {
			if (InternalClipper.crossProductSign(u, v, c) * qSide <= 0 && !isNear(c, s0, s1)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @param edges the ends of each edge, as consecutive pairs
	 */
	boolean isCutNearAny(Point64 u, Point64 v, List<Point64> edges) {
		for (int i = 0; i < edges.size(); i += 2) {
			if (isCutNear(u, v, edges.get(i), edges.get(i + 1))) {
				return true;
			}
		}
		return false;
	}

}
