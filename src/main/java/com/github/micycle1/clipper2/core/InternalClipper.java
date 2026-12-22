package com.github.micycle1.clipper2.core;

import com.github.micycle1.clipper2.engine.PointInPolygonResult;

public final class InternalClipper {

	public static final double MAX_COORD = Long.MAX_VALUE >> 2;
	public static final double MIN_COORD = -MAX_COORD;
	/** The largest valid coordinate, exactly (as a double, it rounds up to 2^61) */
	public static final long MAX_COORD64 = Long.MAX_VALUE >> 2;
	/** The smallest valid coordinate, exactly */
	public static final long MIN_COORD64 = -MAX_COORD64;
	private static final long Invalid64 = Long.MAX_VALUE;

	private static final double FLOATING_POINT_TOLERANCE = 1E-12;
//	private static final double DEFAULT_MIN_EDGE_LENGTH = 0.1;

	private static final String PRECISION_RANGE_ERROR = "Error: Precision is out of range.";

	public static void checkPrecision(int precision) {
		if (precision < -8 || precision > 8) {
			throw new IllegalArgumentException(PRECISION_RANGE_ERROR);
		}
	}

	private InternalClipper() {
	}

	public static boolean isAlmostZero(double value) {
		return (Math.abs(value) <= FLOATING_POINT_TOLERANCE);
	}

	/**
	 * Rounds to the nearest long, with midpoints rounded away from zero. This
	 * matches <code>Math.Round(v, MidpointRounding.AwayFromZero)</code>, which the
	 * reference C# implementation uses whenever floating point coordinates are
	 * converted into integer ones. (Where the reference instead rounds half to
	 * even, to match the C++ <code>nearbyint</code> behaviour, this port uses
	 * {@link Math#rint}.)
	 */
	public static long round(double value) {
		// Math.rint is a single machine instruction but breaks ties to even, so
		// correct the (rare) exact-midpoint case: when rint has rounded towards
		// zero, away-from-zero wants the other neighbour.
		double r = Math.rint(value);
		if (value - r == Math.copySign(0.5, value)) {
			r += Math.copySign(1.0, value);
		}
		return (long) r;
	}

	public static double crossProduct(Point64 pt1, Point64 pt2, Point64 pt3) {
		// typecast to double to avoid potential int overflow
		return ((double) (pt2.x - pt1.x) * (pt3.y - pt2.y) - (double) (pt2.y - pt1.y) * (pt3.x - pt2.x));
	}

	/**
	 * Returns the exact sign (1, 0 or -1) of the cross product of the vectors
	 * pt1->pt2 and pt2->pt3.
	 */
	public static int crossProductSign(Point64 pt1, Point64 pt2, Point64 pt3) {
		return compareProducts(pt2.x - pt1.x, pt3.y - pt2.y, pt2.y - pt1.y, pt3.x - pt2.x);
	}

	/**
	 * @see #crossProductSign(Point64, Point64, Point64)
	 */
	public static int crossProductSign(long x1, long y1, long x2, long y2, long x3, long y3) {
		return compareProducts(x2 - x1, y3 - y2, y2 - y1, x3 - x2);
	}

	public static double dotProduct(Point64 pt1, Point64 pt2, Point64 pt3) {
		// typecast to double to avoid potential int overflow
		return ((double) (pt2.x - pt1.x) * (pt3.x - pt2.x) + (double) (pt2.y - pt1.y) * (pt3.y - pt2.y));
	}

	public static double crossProduct(PointD vec1, PointD vec2) {
		return (vec1.y * vec2.x - vec2.y * vec1.x);
	}

	public static double dotProduct(PointD vec1, PointD vec2) {
		return (vec1.x * vec2.x + vec1.y * vec2.y);
	}

	public static long checkCastInt64(double val) {
		if ((val >= MAX_COORD) || (val <= MIN_COORD)) {
			return Invalid64;
		}
		return round(val);
	}

	/**
	 * Finds the intersection of the lines through two segments. A <code>true</code>
	 * result is non-parallel. The intersection point is also constrained to the
	 * first segment, though it may still lie outside the second.
	 */
	public static boolean getLineIntersectPt(Point64 seg1a, Point64 seg1b, Point64 seg2a, Point64 seg2b, /* out */ Point64 ip) {
		// segments are evaluated from their bottom end, as the sweep does, so that a
		// shared edge rounds to the same point whichever way round it is given
		final boolean rev1 = seg1b.y > seg1a.y || (seg1b.y == seg1a.y && seg1b.x < seg1a.x);
		final boolean rev2 = seg2b.y > seg2a.y || (seg2b.y == seg2a.y && seg2b.x < seg2a.x);
		final Point64 ln1a = rev1 ? seg1b : seg1a;
		final Point64 ln1b = rev1 ? seg1a : seg1b;
		final Point64 ln2a = rev2 ? seg2b : seg2a;
		final Point64 ln2b = rev2 ? seg2a : seg2b;

		// https://en.wikipedia.org/wiki/Line%E2%80%93line_intersection
		double dy1 = (ln1b.y - ln1a.y);
		double dx1 = (ln1b.x - ln1a.x);
		double dy2 = (ln2b.y - ln2a.y);
		double dx2 = (ln2b.x - ln2a.x);

		double det = dy1 * dx2 - dy2 * dx1;

		if (det == 0.0) {
			ip.x = 0;
			ip.y = 0;
			return false;
		}

		// Calculate the intersection parameter 't' along the first line segment
		double t = ((ln1a.x - ln2a.x) * dy2 - (ln1a.y - ln2a.y) * dx2) / det;

		// Determine the intersection point based on 't'
		if (t <= 0.0) {
			ip.x = ln1a.x;
			ip.y = ln1a.y;
		} else if (t >= 1.0) {
			ip.x = ln1b.x;
			ip.y = ln1b.y;
		} else {
			// rounding rather than truncating toward zero keeps 'ip' within half a unit,
			// and rounding the absolute value resolves an exact tie the same way for any
			// segment
			ip.x = (long) Math.rint(ln1a.x + t * dx1);
			ip.y = (long) Math.rint(ln1a.y + t * dy1);
		}

		// Intersection found (even if clamped to endpoints)
		return true;
	}

	public static boolean getLineIntersectPt(PointD ln1a, PointD ln1b, PointD ln2a, PointD ln2b, /* out */ PointD ip) {
		double dy1 = (ln1b.y - ln1a.y);
		double dx1 = (ln1b.x - ln1a.x);
		double dy2 = (ln2b.y - ln2a.y);
		double dx2 = (ln2b.x - ln2a.x);

		double det = dy1 * dx2 - dy2 * dx1;
		if (det == 0.0) {
			ip.x = 0;
			ip.y = 0;
			return false;
		}

		double t = ((ln1a.x - ln2a.x) * dy2 - (ln1a.y - ln2a.y) * dx2) / det;
		if (t <= 0.0) {
			ip.x = ln1a.x;
			ip.y = ln1a.y;
		} else if (t >= 1.0) {
			ip.x = ln1b.x;
			ip.y = ln1b.y;
		} else {
			ip.x = ln1a.x + t * dx1;
			ip.y = ln1a.y + t * dy1;
		}
		return true;
	}

	public static boolean getSegmentIntersectPt(Point64 ln1a, Point64 ln1b, Point64 ln2a, Point64 ln2b, /* out */ Point64 ip) {
		return getLineIntersectPt(ln1a, ln1b, ln2a, ln2b, ip);
	}

	@Deprecated
	public static boolean getIntersectPoint(Point64 ln1a, Point64 ln1b, Point64 ln2a, Point64 ln2b, /* out */ Point64 ip) {
		return getLineIntersectPt(ln1a, ln1b, ln2a, ln2b, ip);
	}

	public static boolean segsIntersect(Point64 seg1a, Point64 seg1b, Point64 seg2a, Point64 seg2b) {
		return segsIntersect(seg1a, seg1b, seg2a, seg2b, false);
	}

	public static boolean segsIntersect(Point64 seg1a, Point64 seg1b, Point64 seg2a, Point64 seg2b, boolean inclusive) {
		double dy1 = (seg1b.y - seg1a.y);
		double dx1 = (seg1b.x - seg1a.x);
		double dy2 = (seg2b.y - seg2a.y);
		double dx2 = (seg2b.x - seg2a.x);
		double cp = dy1 * dx2 - dy2 * dx1;
		if (cp == 0) {
			return false; // parallel (and collinear) segments never 'intersect'
		}

		if (inclusive) {
			// nb: a zero t (or u) only places an end point on the other segment's infinite
			// line, so both must be in range (upstream returns true early here)
			final double t = ((seg1a.x - seg2a.x) * dy2 - (seg1a.y - seg2a.y) * dx2);
			final double u = ((seg1a.x - seg2a.x) * dy1 - (seg1a.y - seg2a.y) * dx1);
			if (cp > 0) {
				return t >= 0 && t <= cp && u >= 0 && u <= cp;
			}
			return t <= 0 && t >= cp && u <= 0 && u >= cp;
		}

		double t = ((seg1a.x - seg2a.x) * dy2 - (seg1a.y - seg2a.y) * dx2);
		if (t == 0) {
			return false;
		}
		if (t > 0) {
			if (cp < 0 || t >= cp) {
				return false;
			}
		} else if (cp > 0 || t <= cp) {
			return false;
		}

		t = ((seg1a.x - seg2a.x) * dy1 - (seg1a.y - seg2a.y) * dx1);
		if (t == 0) {
			return false;
		}
		if (t > 0) {
			return (cp > 0 && t < cp);
		}
		return (cp < 0 && t > cp);
	}

	public static Point64 getClosestPtOnSegment(Point64 offPt, Point64 seg1, Point64 seg2) {
		if (seg1.x == seg2.x && seg1.y == seg2.y) {
			return seg1;
		}
		double dx = (seg2.x - seg1.x);
		double dy = (seg2.y - seg1.y);
		double q = ((offPt.x - seg1.x) * dx + (offPt.y - seg1.y) * dy) / ((dx * dx) + (dy * dy));
		if (q < 0) {
			q = 0;
		} else if (q > 1) {
			q = 1;
		}
		// nb: sum as integers, since a double can't hold every large coordinate
		return new Point64(seg1.x + (long) Math.rint(q * dx), seg1.y + (long) Math.rint(q * dy));
	}

	public static PointD getClosestPtOnSegment(PointD offPt, PointD seg1, PointD seg2) {
		if (seg1.x == seg2.x && seg1.y == seg2.y) {
			return seg1;
		}
		double dx = (seg2.x - seg1.x);
		double dy = (seg2.y - seg1.y);
		double q = ((offPt.x - seg1.x) * dx + (offPt.y - seg1.y) * dy) / ((dx * dx) + (dy * dy));
		if (q < 0) {
			q = 0;
		} else if (q > 1) {
			q = 1;
		}
		return new PointD(seg1.x + q * dx, seg1.y + q * dy);
	}

	public static PointInPolygonResult pointInPolygon(Point64 pt, Path64 polygon) {
		int len = polygon.size(), start = 0;
		if (len < 3) {
			return PointInPolygonResult.IsOutside;
		}

		while (start < len && polygon.get(start).y == pt.y) {
			start++;
		}
		if (start == len) {
			return PointInPolygonResult.IsOutside;
		}

		boolean isAbove = polygon.get(start).y < pt.y, startingAbove = isAbove;
		int val = 0, i = start + 1, end = len;
		while (true) {
			if (i == end) {
				if (end == 0 || start == 0) {
					break;
				}
				end = start;
				i = 0;
			}

			if (isAbove) {
				while (i < end && polygon.get(i).y < pt.y) {
					i++;
				}
				if (i == end) {
					continue;
				}
			} else {
				while (i < end && polygon.get(i).y > pt.y) {
					i++;
				}
				if (i == end) {
					continue;
				}
			}

			Point64 curr = polygon.get(i), prev;
			if (i > 0) {
				prev = polygon.get(i - 1);
			} else {
				prev = polygon.get(len - 1);
			}

			if (curr.y == pt.y) {
				if (curr.x == pt.x || (curr.y == prev.y && ((pt.x < prev.x) != (pt.x < curr.x)))) {
					return PointInPolygonResult.IsOn;
				}
				i++;
				if (i == start) {
					break;
				}
				continue;
			}

			if (pt.x < curr.x && pt.x < prev.x) {
				// we're only interested in edges crossing on the left
			} else if (pt.x > prev.x && pt.x > curr.x) {
				val = 1 - val; // toggle val
			} else {
				int cps = crossProductSign(prev, curr, pt);
				if (cps == 0) {
					return PointInPolygonResult.IsOn;
				}
				if ((cps < 0) == isAbove) {
					val = 1 - val;
				}
			}
			isAbove = !isAbove;
			i++;
		}

		if (isAbove != startingAbove) {
			if (i == len) {
				i = 0;
			}
			int cps = (i == 0) ? crossProductSign(polygon.get(len - 1), polygon.get(0), pt) : crossProductSign(polygon.get(i - 1), polygon.get(i), pt);
			if (cps == 0) {
				return PointInPolygonResult.IsOn;
			}
			if ((cps < 0) == isAbove) {
				val = 1 - val;
			}
		}

		if (val == 0) {
			return PointInPolygonResult.IsOutside;
		}
		return PointInPolygonResult.IsInside;
	}

	/**
	 * Given three points, returns true if they are collinear.
	 */
	public static boolean isCollinear(Point64 pt1, Point64 sharedPt, Point64 pt2) {
		long a = sharedPt.x - pt1.x;
		long b = pt2.y - sharedPt.y;
		long c = sharedPt.y - pt1.y;
		long d = pt2.x - sharedPt.x;
		// use the exact‐arithmetic product test
		return productsAreEqual(a, b, c, d);
	}

	/**
	 * Returns the high 64 bits of the signed 128-bit product <code>a * b</code>.
	 * (The low 64 bits are simply <code>a * b</code>.) This is equivalent to
	 * <code>Math.multiplyHigh()</code>, which requires Java 9.
	 */
	public static long multiplyHigh(long a, long b) {
		final long MASK_32 = 0xFFFFFFFFL;
		final long aLow = a & MASK_32;
		final long aHigh = a >> 32;
		final long bLow = b & MASK_32;
		final long bHigh = b >> 32;

		final long x1 = aLow * bLow;
		final long x2 = aHigh * bLow + (x1 >>> 32);
		final long x3 = aLow * bHigh + (x2 & MASK_32);

		return aHigh * bHigh + (x2 >> 32) + (x3 >> 32);
	}

	/**
	 * Compares two products exactly (as signed 128-bit values).
	 *
	 * @return 1, 0 or -1 as <code>a * b</code> is greater than, equal to or less
	 *         than <code>c * d</code>
	 */
	public static int compareProducts(long a, long b, long c, long d) {
		final long abHigh = multiplyHigh(a, b);
		final long cdHigh = multiplyHigh(c, d);
		if (abHigh != cdHigh) {
			return abHigh > cdHigh ? 1 : -1;
		}
		return Long.compareUnsigned(a * b, c * d);
	}

	/**
	 * Returns true if (and only if) a * b == c * d.
	 */
	private static boolean productsAreEqual(long a, long b, long c, long d) {
		return a * b == c * d && multiplyHigh(a, b) == multiplyHigh(c, d);
	}

	public static Rect64 getBounds(Path64 path) {
		if (path.isEmpty()) {
			return new Rect64();
		}
		Rect64 result = com.github.micycle1.clipper2.Clipper.InvalidRect64.clone();
		for (Point64 pt : path) {
			if (pt.x < result.left) {
				result.left = pt.x;
			}
			if (pt.x > result.right) {
				result.right = pt.x;
			}
			if (pt.y < result.top) {
				result.top = pt.y;
			}
			if (pt.y > result.bottom) {
				result.bottom = pt.y;
			}
		}
		return result;
	}

	public static boolean path2ContainsPath1(Path64 path1, Path64 path2) {
		// accommodate potential rounding error before deciding either way
		PointInPolygonResult pip = PointInPolygonResult.IsOn;
		for (Point64 pt : path1) {
			switch (pointInPolygon(pt, path2)) {
			case IsOutside:
				if (pip == PointInPolygonResult.IsOutside) {
					return false;
				}
				pip = PointInPolygonResult.IsOutside;
				break;
			case IsInside:
				if (pip == PointInPolygonResult.IsInside) {
					return true;
				}
				pip = PointInPolygonResult.IsInside;
				break;
			default:
				break;
			}
		}
		if (pip != PointInPolygonResult.IsInside) {
			return false;
		}
		// result is likely true but check midpoint
		Point64 mp = getBounds(path1).midPoint();
		return pointInPolygon(mp, path2) == PointInPolygonResult.IsInside;
	}

}
