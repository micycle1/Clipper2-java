package com.github.micycle1.clipper2.core;

/**
 * The PointD structure is used to represent a single floating point coordinate.
 * A series of these coordinates forms a PathD structure.
 */
public final class PointD {

	public double x;
	public double y;

	public PointD() {
	}

	public PointD(PointD pt) {
		x = pt.x;
		y = pt.y;
	}

	public PointD(Point64 pt) {
		x = pt.x;
		y = pt.y;
	}

	public PointD(PointD pt, double scale) {
		x = pt.x * scale;
		y = pt.y * scale;
	}

	public PointD(Point64 pt, double scale) {
		x = pt.x * scale;
		y = pt.y * scale;
	}

	public PointD(long x, long y) {
		this.x = x;
		this.y = y;
	}

	public PointD(double x, double y) {
		this.x = x;
		this.y = y;
	}

	public void negate() {
		x = -x;
		y = -y;
	}

	@Override
	public final String toString() {
		return String.format("(%1$f,%2$f) ", x, y);
	}

	/**
	 * Returns true when the points are equal to within a tiny tolerance, unlike
	 * {@link #equals(Object)}, which is exact.
	 */
	public static boolean opEquals(PointD lhs, PointD rhs) {
		return InternalClipper.isAlmostZero(lhs.x - rhs.x) && InternalClipper.isAlmostZero(lhs.y - rhs.y);
	}

	public static boolean opNotEquals(PointD lhs, PointD rhs) {
		return !InternalClipper.isAlmostZero(lhs.x - rhs.x) || !InternalClipper.isAlmostZero(lhs.y - rhs.y);
	}

	/**
	 * Compares coordinates exactly, so that equality is transitive and consistent
	 * with {@link #hashCode()}. (0.0 equals -0.0, and NaN equals NaN.)
	 *
	 * @see #opEquals(PointD, PointD)
	 */
	@Override
	public final boolean equals(Object obj) {
		if (obj instanceof PointD) {
			PointD p = (PointD) obj;
			// nb: adding 0.0 turns -0.0 into 0.0
			return Double.compare(x + 0.0, p.x + 0.0) == 0 && Double.compare(y + 0.0, p.y + 0.0) == 0;
		}
		return false;
	}

	@Override
	public final int hashCode() {
		return 31 * Double.hashCode(x + 0.0) + Double.hashCode(y + 0.0);
	}

	@Override
	public PointD clone() {
		return new PointD(x, y);
	}
}