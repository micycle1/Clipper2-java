package com.github.micycle1.clipper2.offset;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.ClipType;
import com.github.micycle1.clipper2.core.FillRule;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.PathD;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.PointD;
import com.github.micycle1.clipper2.core.Rect64;
import com.github.micycle1.clipper2.engine.Clipper64;
import com.github.micycle1.clipper2.engine.PolyTree64;

/**
 * Manages the process of offsetting (inflating/deflating) both open and closed
 * paths using different join types and end types.
 * <p>
 * Geometric <b>offsetting</b> refers to the process of creating <b>parallel
 * curves</b> that are offset a specified distance from their primary curves.
 * <p>
 * Library users will rarely need to access this class directly since it's
 * generally easier to use the
 * {@link Clipper#inflatePaths(Paths64, double, JoinType, EndType)
 * inflatePaths()} function for polygon offsetting.
 * <p>
 * <b>Notes:</b>
 * <ul>
 * <li>When offsetting <i>closed</i> paths (polygons), a positive offset delta
 * specifies how much outer polygon contours will expand and inner "hole"
 * contours will contract. The converse occurs with negative deltas.</li>
 * <li>You cannot offset <i>open</i> paths (polylines) with negative deltas
 * because it's not possible to contract/shrink open paths.</li>
 * <li>When offsetting, it's important not to confuse <b>EndType.Polygon</b>
 * with <b>EndType.Joined</b>. <b>EndType.Polygon</b> should be used when
 * offsetting polygons (closed paths). <b>EndType.Joined</b> should be used with
 * polylines (open paths).</li>
 * <li>Offsetting should <b>not</b> be performed on <b>intersecting closed
 * paths</b>, as doing so will almost always produce undesirable results.
 * Intersections must be removed before offsetting, which can be achieved
 * through a <b>Union</b> clipping operation.</li>
 * <li>It is OK to offset self-intersecting open paths (polylines), though the
 * intersecting (overlapping) regions will be flattened in the solution
 * polygon.</li>
 * <li>Whatever the <b>winding direction</b> of paths prior to offsetting, outer
 * paths in the solution will always have <b>Positive orientation</b> and holes
 * will be negative (unless {@link #setReverseSolution(boolean) reverseSolution}
 * is enabled).</li>
 * <li>When offsetting closed paths (polygons), holes must be wound against the
 * outer paths that contain them, though either may be the positive ones. In each
 * group of paths added together, the largest path is presumed to be an outer
 * (unless it lies directly inside an outer of an oppositely wound group). Holes
 * that aren't inside any outer path are ignored.</li>
 * <li>Closed paths without any area (single points and flat paths) are removed by
 * negative deltas.</li>
 * <li>Path <b>order</b> following offsetting very likely <i>won't</i> match
 * path order prior to offsetting.</li>
 * <li>While the ClipperOffset class itself won't accept paths with floating
 * point coordinates, the <b>InflatePaths</b> function will accept paths with
 * floating point coordinates.</li>
 * <li>Redundant segments should be removed before offsetting (see
 * {@link Clipper#simplifyPaths(Paths64, double) simplifyPaths()}), and between
 * offsetting operations too. These redundant segments not only slow down
 * offsetting, but they can cause unexpected blemishes in offset solutions.</li>
 * <li>Offsetting fails, leaving an empty solution and a non-zero
 * {@link #getErrorCode() error code}, when coordinates exceed the permitted range
 * (&plusmn;2<sup>61</sup>). See also {@link #setClampToRange(boolean)
 * clampToRange}.</li>
 * </ul>
 */
public class ClipperOffset {

	/**
	 * The {@link #getErrorCode() error code} set when a delta, or an input or
	 * offset coordinate, exceeds the permitted range, or when an arc needs too many
	 * steps to build.
	 */
	public static final int RANGE_ERROR = 64;

	private static final double TOLERANCE = 1.0E-12;

	/*
	 * Clipper2 approximates arcs by using series of relatively short straight line
	 * segments. And logically, shorter line segments will produce better arc
	 * approximations. But very short segments can degrade performance, usually with
	 * little or no discernable improvement in curve quality. Very short segments
	 * can even detract from curve quality, due to the effects of integer rounding.
	 * Since there isn't an optimal number of line segments for any given arc radius
	 * (that perfectly balances curve approximation with performance), arc tolerance
	 * is user defined. Nevertheless, when the user doesn't define an arc tolerance
	 * (ie leaves alone the 0 default value), the calculated default arc tolerance
	 * (offset_radius / 500) generally produces good (smooth) arc approximations
	 * without producing excessively small segment lengths. See also:
	 * https://github.com/PolyClipping/Clipper2/wiki/Trigonometry
	 */
	private static final double ARC_CONST = 0.002; // <-- 1/500

	/**
	 * The largest double below MAX_COORD, and so the largest delta magnitude, which
	 * a clamped delta takes
	 */
	private static final double MAX_DELTA = 0x1.fffffffffffffp60;
	/**
	 * Clamping caps a full circle's arc steps here, which still builds an arc of any
	 * delta and fits an int
	 */
	private static final double CLAMPED_STEPS_PER_360 = 0x1p20;

	private final List<Group> groupList = new ArrayList<>();
	private Path64 pathOut = new Path64();
	private final PathD normals = new PathD();
	private Paths64 solution;
	private PolyTree64 solutionTree;
	private int errorCode;
	private double groupDelta; // *0.5 for open paths; *-1.0 for negative areas
	private double delta;
	private double mitLimSqr;
	private double stepsPerRad;
	private double stepSin;
	private double stepCos;
	private JoinType joinType;
	private double arcTolerance;
	private boolean mergeGroups;
	private double miterLimit;
	private boolean preserveCollinear;
	private boolean reverseSolution;
	private boolean nonNegativeInput;
	private boolean clampToRange;
	private boolean concaveCrossings;
	private DeltaCallback64 deltaCallback;

	/**
	 * @see #ClipperOffset(double, double, boolean, boolean)
	 */
	public ClipperOffset(double miterLimit, double arcTolerance, boolean preserveCollinear) {
		this(miterLimit, arcTolerance, preserveCollinear, false);
	}

	/**
	 * @see #ClipperOffset(double, double, boolean, boolean)
	 */
	public ClipperOffset(double miterLimit, double arcTolerance) {
		this(miterLimit, arcTolerance, false, false);
	}

	/**
	 * @see #ClipperOffset(double, double, boolean, boolean)
	 */
	public ClipperOffset(double miterLimit) {
		this(miterLimit, 0.0, false, false);
	}

	/**
	 * Creates a ClipperOffset object, using default parameters.
	 *
	 * @see #ClipperOffset(double, double, boolean, boolean)
	 */
	public ClipperOffset() {
		this(2.0, 0.0, false, false);
	}

	/**
	 * Creates a ClipperOffset object, using the supplied parameters.
	 *
	 * @param miterLimit        This property sets the maximum distance in multiples
	 *                          of groupDelta that vertices can be offset from their
	 *                          original positions before squaring is applied.
	 *                          (Squaring truncates a miter by 'cutting it off' at 1
	 *                          × groupDelta distance from the original vertex.)
	 *                          <p>
	 *                          The default value for <code>miterLimit</code> is 2
	 *                          (i.e. twice groupDelta). This is also the smallest
	 *                          MiterLimit that's allowed. If mitering was
	 *                          unrestricted (ie without any squaring), then offsets
	 *                          at very acute angles would generate unacceptably
	 *                          long 'spikes'.
	 * @param arcTolerance      Since flattened paths can never perfectly represent
	 *                          arcs (see Trigonometry), this property specifies a
	 *                          maximum acceptable imperfection for rounded curves
	 *                          during offsetting.
	 *                          <p>
	 *                          It's important to make arcTolerance a sensible
	 *                          fraction of the offset groupDelta (arc radius).
	 *                          Large tolerances relative to the offset groupDelta
	 *                          will produce poor arc approximations but, just as
	 *                          importantly, very small tolerances will slow
	 *                          offsetting performance without noticeably improving
	 *                          curve quality.
	 *                          <p>
	 *                          arcTolerance is only relevant when offsetting with
	 *                          {@link JoinType#Round} and / or
	 *                          {@link EndType#Round} (see
	 *                          {{@link #addPath(Path64, JoinType, EndType)
	 *                          addPath()} and
	 *                          {@link #addPaths(Paths64, JoinType, EndType)
	 *                          addPaths()}. The default arcTolerance is 0.0, which
	 *                          enables automatic scaling (offset radius / 500).
	 * @param preserveCollinear When adjacent edges are collinear in closed path
	 *                          solutions, the common vertex can safely be removed
	 *                          to simplify the solution without altering path
	 *                          shape. However, because some users prefer to retain
	 *                          these common vertices, this feature is optional.
	 *                          Nevertheless, when adjacent edges in solutions are
	 *                          collinear and also create a 'spike' by overlapping,
	 *                          the vertex creating the spike will be removed
	 *                          irrespective of the PreserveCollinear setting. This
	 *                          property is false by default.
	 * @param reverseSolution   reverses the solution's orientation
	 */
	public ClipperOffset(double miterLimit, double arcTolerance, boolean preserveCollinear, boolean reverseSolution) {
		setMiterLimit(miterLimit);
		setArcTolerance(arcTolerance);
		setMergeGroups(true);
		setPreserveCollinear(preserveCollinear);
		setReverseSolution(reverseSolution);
	}

	public final void clear() {
		groupList.clear();
		normals.clear();
	}

	public final void addPath(Path64 path, JoinType joinType, EndType endType) {
		Paths64 pp = new Paths64(Arrays.asList(path));
		addPaths(pp, joinType, endType);
	}

	public final void addPaths(Paths64 paths, JoinType joinType, EndType endType) {
		int cnt = paths.size();
		if (cnt == 0) {
			return;
		}
		groupList.add(new Group(paths, joinType, endType));
	}

	private int CalcSolutionCapacity() {
		int result = 0;
		for (Group g : groupList) {
			result += (g.endType == EndType.Joined) ? g.inPaths.size() * 2 : g.inPaths.size();
		}
		return result;
	}

	private void ExecuteInternal(double delta) {
		errorCode = 0;
		delta = CheckDelta(delta);
		if (errorCode != 0 || groupList.isEmpty()) {
			return;
		}

		if (!clampToRange) {
			for (Group group : groupList) {
				if (group.outOfRange) {
					errorCode |= RANGE_ERROR;
					return;
				}
			}
		}

		solution.ensureCapacity(CalcSolutionCapacity());
		GroupOrienter.setGroupOrientations(groupList);

		if (Math.abs(delta) < 0.5) { // ie: offset is insignificant
			for (Group group : groupList) {
				// an open path is only as wide as its delta, so an insignificant delta leaves
				// nothing
				if (group.endType != EndType.Polygon) {
					continue;
				}
				for (int i = 0; i < group.inPaths.size(); i++) {
					if (group.isStray(i)) {
						continue;
					}
					Path64 path = group.inPaths.get(i);
					solution.add(group.isReversed ? Clipper.reversePath(path) : path);
				}
			}
		} else {
			concaveCrossings = nonNegativeInput && delta > 0 && delta < 0x1p44 && deltaCallback == null;
			for (Group group : groupList) {
				concaveCrossings = concaveCrossings && group.joinType == JoinType.Round && group.endType == EndType.Polygon;
			}

			this.mitLimSqr = (miterLimit <= 1 ? 2.0 : 2.0 / Clipper.sqr(miterLimit));
			this.delta = delta;

			for (Group group : groupList) {
				DoGroupOffset(group);
				if (errorCode != 0) {
					solution.clear();
					break;
				}
			}
		}

		if (solution.isEmpty()) {
			return;
		}

		// an insignificant offset only copied the input, which its group already checked
		if (Math.abs(delta) >= 0.5 && !FitToCoordRange(solution)) {
			solution.clear();
			return;
		}

		// clean up self-intersections ...
		Clipper64 c = new Clipper64();
		c.setPreserveCollinear(preserveCollinear);
		c.setReverseSolution(reverseSolution);
		c.addSubject(solution);
		// outers are wound positively, whatever the orientation of the input
		if (solutionTree != null) {
			c.execute(ClipType.Union, FillRule.Positive, solutionTree);
		} else {
			c.execute(ClipType.Union, FillRule.Positive, solution);
		}
	}

	/**
	 * Offsets all the added paths.
	 *
	 * @param delta    the offset distance.
	 * @param solution receives the offset paths. It will be empty when
	 *                 {@link #getErrorCode()} is non-zero.
	 */
	public final void execute(double delta, Paths64 solution) {
		solution.clear();
		solutionTree = null;
		this.solution = solution;
		ExecuteInternal(delta);
		this.solution = null;
	}

	/**
	 * Offsets all the added paths, with the callback giving the delta at each
	 * vertex. The callback remains assigned (see {@link #setDeltaCallBack64}), so
	 * it's also used by any later execution.
	 *
	 * @param deltaCallback64 the callback that calculates each vertex's delta.
	 * @param solution        receives the offset paths. It will be empty when
	 *                        {@link #getErrorCode()} is non-zero.
	 */
	public void execute(DeltaCallback64 deltaCallback64, Paths64 solution) {
		deltaCallback = deltaCallback64;
		execute(1.0, solution);
	}

	/**
	 * Offsets all the added paths.
	 *
	 * @param delta        the offset distance.
	 * @param solutionTree receives the offset polygons. It will be empty when
	 *                     {@link #getErrorCode()} is non-zero.
	 */
	public void execute(double delta, PolyTree64 solutionTree) {
		solutionTree.clear();
		this.solutionTree = solutionTree;
		solution = new Paths64();
		ExecuteInternal(delta);
		solution = null;
		this.solutionTree = null;
	}

	/**
	 * Returns the outcome of the most recent execution.
	 *
	 * @return 0 when it succeeded, otherwise {@link #RANGE_ERROR} (in which case
	 *         the solution is empty).
	 * @see #setClampToRange(boolean)
	 */
	public final int getErrorCode() {
		return errorCode;
	}

	public final double getArcTolerance() {
		return arcTolerance;
	}

	public final void setArcTolerance(double value) {
		arcTolerance = value;
	}

	public final boolean getMergeGroups() {
		return mergeGroups;
	}

	public final void setMergeGroups(boolean value) {
		mergeGroups = value;
	}

	public final double getMiterLimit() {
		return miterLimit;
	}

	public final void setMiterLimit(double value) {
		miterLimit = value;
	}

	public final boolean getPreserveCollinear() {
		return preserveCollinear;
	}

	public final void setPreserveCollinear(boolean value) {
		preserveCollinear = value;
	}

	public final boolean getReverseSolution() {
		return reverseSolution;
	}

	public final void setReverseSolution(boolean value) {
		reverseSolution = value;
	}

	public final boolean getNonNegativeInput() {
		return nonNegativeInput;
	}

	/**
	 * Enable only when the combined input winds nowhere negatively after group
	 * orientation, as for any boolean result. Growing round offsets then emit some
	 * concave joins as the single point where their offset edges cross. That rounds
	 * differently, so boundaries may move by about a unit and features narrower
	 * than that may open or close. This property is false by default.
	 */
	public final void setNonNegativeInput(boolean value) {
		nonNegativeInput = value;
	}

	public final boolean getClampToRange() {
		return clampToRange;
	}

	/**
	 * Enable to clamp what would otherwise fail with {@link #RANGE_ERROR}. A delta
	 * whose magnitude reaches the coordinate limit (2^61), from <code>execute</code>
	 * or the delta callback, keeps its sign at the largest magnitude below that
	 * limit. Input and output coordinates beyond the limit saturate to it, which can
	 * cut across the region where an edge left the range. Arc steps are capped at a
	 * rate of 2^20 per full circle, so arcs can be coarser than
	 * <code>arcTolerance</code> asks. A NaN delta can't be clamped and still fails.
	 * This property is false by default.
	 */
	public final void setClampToRange(boolean value) {
		clampToRange = value;
	}

	/**
	 * Assigns a callback that calculates the delta at each vertex, in place of the
	 * delta passed to <code>execute</code>. That delta must still be in range and at
	 * least 0.5 in magnitude (eg 1.0), otherwise the callback isn't used. Assign
	 * null to remove it.
	 */
	public final void setDeltaCallBack64(DeltaCallback64 callback) {
		deltaCallback = callback;
	}

	public final DeltaCallback64 getDeltaCallBack64() {
		return deltaCallback;
	}

	/**
	 * Converts safely to a long when rounded, to be saturated to the coordinate
	 * range as an integer later
	 */
	private static double ClampCoord(double v) {
		return Math.max(InternalClipper.MIN_COORD, Math.min(v, InternalClipper.MAX_COORD));
	}

	private static long ClampCoord(long v) {
		return Math.max(InternalClipper.MIN_COORD64, Math.min(v, InternalClipper.MAX_COORD64));
	}

	/**
	 * Adds an offset to a centre as ellipse() does, but keeps a large centre's
	 * precision and saturates the sum to the coordinate range without overflowing
	 */
	private static long SaturatedSum(long centre, double offset) {
		final long exactLimit = 1L << 53;

		// a double holds such a centre exactly, so this is ellipse()'s own sum
		if (centre >= -exactLimit && centre <= exactLimit) {
			return ClampCoord(InternalClipper.round(ClampCoord(centre + offset)));
		}

		// a double would drop this centre's low bits, so the origin's rounded offset is
		// translated as an integer instead
		final long d = InternalClipper.round(offset);
		return Math.max(InternalClipper.MIN_COORD64 - d, Math.min(centre, InternalClipper.MAX_COORD64 - d)) + d;
	}

	/**
	 * Returns true when any coordinate is beyond MIN_COORD64 or MAX_COORD64.
	 */
	static boolean IsOutOfRange(Paths64 paths) {
		// shifted by MAX_COORD64, an in-range coordinate lies within 0..2 * MAX_COORD64,
		// and any other makes it or its distance to 2 * MAX_COORD64 wrap and set the top
		// bit
		final long span = 2 * InternalClipper.MAX_COORD64;
		long bits = 0;
		for (Path64 path : paths) {
			for (Point64 pt : path) {
				final long x = pt.x + InternalClipper.MAX_COORD64;
				final long y = pt.y + InternalClipper.MAX_COORD64;
				bits |= x | (span - x) | y | (span - y);
			}
		}
		return bits < 0;
	}

	static void SaturateToCoordRange(Paths64 paths) {
		for (Path64 path : paths) {
			for (int i = 0; i < path.size(); i++) {
				// nb: points may be shared with other paths, so they're replaced, not modified
				final Point64 pt = path.get(i);
				final long x = ClampCoord(pt.x);
				final long y = ClampCoord(pt.y);
				if (x != pt.x || y != pt.y) {
					path.set(i, new Point64(x, y));
				}
			}
		}
	}

	private static PointD GetUnitNormal(Point64 pt1, Point64 pt2) {
		double dx = (pt2.x - pt1.x);
		double dy = (pt2.y - pt1.y);
		if ((dx == 0) && (dy == 0)) {
			return new PointD();
		}

		double f = 1.0 / Math.sqrt(dx * dx + dy * dy);
		dx *= f;
		dy *= f;

		return new PointD(dy, -dx);
	}

	private static PointD TranslatePoint(PointD pt, double dx, double dy) {
		return new PointD(pt.x + dx, pt.y + dy);
	}

	private static PointD ReflectPoint(PointD pt, PointD pivot) {
		return new PointD(pivot.x + (pivot.x - pt.x), pivot.y + (pivot.y - pt.y));
	}

	private static boolean AlmostZero(double value) {
		return AlmostZero(value, 0.001);
	}

	private static boolean AlmostZero(double value, double epsilon) {
		return Math.abs(value) < epsilon;
	}

	private static double Hypotenuse(double x, double y) {
		return Math.sqrt(x * x + y * y);
	}

	private static double Distance(Point64 pt1, Point64 pt2) {
		return Hypotenuse(pt1.x - pt2.x, pt1.y - pt2.y);
	}

	private static PointD NormalizeVector(PointD vec) {
		double h = Hypotenuse(vec.x, vec.y);
		if (AlmostZero(h)) {
			return new PointD(0, 0);
		}
		double inverseHypot = 1 / h;
		return new PointD(vec.x * inverseHypot, vec.y * inverseHypot);
	}

	private static PointD GetAvgUnitVector(PointD vec1, PointD vec2) {
		return NormalizeVector(new PointD(vec1.x + vec2.x, vec1.y + vec2.y));
	}

	/**
	 * Returns true when every vertex lies on one line, so the path encloses no area
	 */
	private static boolean IsFlat(Path64 path) {
		final Point64 pt0 = path.get(0);
		Point64 pt1 = null;
		for (Point64 pt : path) {
			if (pt1 == null) {
				if (pt.opNotEquals(pt0)) {
					pt1 = pt;
				}
			} else if (InternalClipper.crossProductSign(pt0, pt1, pt) != 0) {
				return false;
			}
		}
		return true;
	}

	private Point64 GetPerpendic(Point64 pt, PointD norm) {
		return new Point64(pt.x + norm.x * groupDelta, pt.y + norm.y * groupDelta);
	}

	private PointD GetPerpendicD(Point64 pt, PointD norm) {
		return new PointD(pt.x + norm.x * groupDelta, pt.y + norm.y * groupDelta);
	}

	/**
	 * A delta past MAX_COORD, infinite or NaN can put offset points beyond what
	 * Point64 holds. Clamping keeps its sign at the largest valid magnitude, but a
	 * NaN has no magnitude to clamp, so it fails either way.
	 *
	 * @return a valid delta, or 0 (with the error code set) on failure
	 */
	private double CheckDelta(double delta) {
		if (Math.abs(delta) < InternalClipper.MAX_COORD) {
			return delta;
		}
		if (clampToRange && !Double.isNaN(delta)) {
			return Math.copySign(MAX_DELTA, delta);
		}
		errorCode |= RANGE_ERROR;
		return 0;
	}

	/**
	 * The unions that tidy an offset need its points within MAX_COORD, which a large
	 * delta or miter can carry them past. Clamping saturates each coordinate beyond
	 * it instead, which only this rare path pays for.
	 */
	private boolean FitToCoordRange(Paths64 paths) {
		if (!IsOutOfRange(paths)) {
			return true;
		}
		if (!clampToRange) {
			errorCode |= RANGE_ERROR;
			return false;
		}
		SaturateToCoordRange(paths);
		return true;
	}

	private void SetArcSteps(double delta) {
		// calculate the number of steps required to approximate a circle
		// (see https://github.com/PolyClipping/Clipper2/wiki/Trigonometry)
		// arcTol - when arcTolerance is undefined (0) then curve imprecision
		// will be relative to the size of the offset (delta). Obviously very
		// large offsets will almost always require much less precision.
		double absDelta = Math.abs(delta);
		double arcTol = arcTolerance > TOLERANCE ? Math.min(absDelta, arcTolerance) : absDelta * ARC_CONST;
		double stepsPer360 = Math.min(Math.PI / Math.acos(1 - arcTol / absDelta), absDelta * Math.PI);
		if (clampToRange && stepsPer360 > CLAMPED_STEPS_PER_360) {
			stepsPer360 = CLAMPED_STEPS_PER_360;
		}
		stepSin = Math.sin((2 * Math.PI) / stepsPer360);
		stepCos = Math.cos((2 * Math.PI) / stepsPer360);
		if (delta < 0.0) {
			stepSin = -stepSin;
		}
		stepsPerRad = stepsPer360 / (2 * Math.PI);
	}

	private void DoBevel(Path64 path, int j, int k) {
		Point64 pt1, pt2;
		if (j == k) {
			double absDelta = Math.abs(groupDelta);
			pt1 = new Point64(path.get(j).x - absDelta * normals.get(j).x, path.get(j).y - absDelta * normals.get(j).y);
			pt2 = new Point64(path.get(j).x + absDelta * normals.get(j).x, path.get(j).y + absDelta * normals.get(j).y);
		} else {
			pt1 = new Point64(path.get(j).x + groupDelta * normals.get(k).x, path.get(j).y + groupDelta * normals.get(k).y);
			pt2 = new Point64(path.get(j).x + groupDelta * normals.get(j).x, path.get(j).y + groupDelta * normals.get(j).y);
		}
		pathOut.add(pt1);
		pathOut.add(pt2);
	}

	private void DoSquare(Path64 path, int j, int k) {
		PointD vec;
		if (j == k) {
			vec = new PointD(normals.get(j).y, -normals.get(j).x);
		} else {
			vec = GetAvgUnitVector(new PointD(-normals.get(k).y, normals.get(k).x), new PointD(normals.get(j).y, -normals.get(j).x));
		}
		double absDelta = Math.abs(groupDelta);
		// now offset the original vertex delta units along unit vector
		PointD ptQ = new PointD(path.get(j));
		ptQ = TranslatePoint(ptQ, absDelta * vec.x, absDelta * vec.y);

		// get perpendicular vertices
		PointD pt1 = TranslatePoint(ptQ, groupDelta * vec.y, groupDelta * -vec.x);
		PointD pt2 = TranslatePoint(ptQ, groupDelta * -vec.y, groupDelta * vec.x);
		// get 2 vertices along one edge offset
		PointD pt3 = GetPerpendicD(path.get(k), normals.get(k));
		PointD pt4;
		if (j == k) {
			pt4 = new PointD(pt3.x + vec.x * groupDelta, pt3.y + vec.y * groupDelta);
		} else {
			pt4 = GetPerpendicD(path.get(j), normals.get(k));
		}
		PointD pt = new PointD();
		if (!InternalClipper.getLineIntersectPt(pt1, pt2, pt3, pt4, pt)) {
			pt = ptQ; // the lines are parallel
		}

		// get the second intersect point through reflecion
		if (j == k) {
			pathOut.add(new Point64(ReflectPoint(pt, ptQ)));
			pathOut.add(new Point64(pt));
		} else {
			pathOut.add(new Point64(pt));
			pathOut.add(new Point64(ReflectPoint(pt, ptQ)));
		}
	}

	private void DoMiter(Path64 path, int j, int k, double cosA) {
		final double q = groupDelta / (cosA + 1);
		double x = path.get(j).x + (normals.get(k).x + normals.get(j).x) * q;
		double y = path.get(j).y + (normals.get(k).y + normals.get(j).y) * q;

		// a large miter limit can carry a sharp join's point past what Point64 holds,
		// even with delta in range
		if (!(Math.abs(x) < 0x1p63 && Math.abs(y) < 0x1p63)) {
			if (!clampToRange) {
				errorCode |= RANGE_ERROR;
				return;
			}
			x = ClampCoord(x);
			y = ClampCoord(y);
		}
		pathOut.add(new Point64(x, y));
	}

	private void DoRound(Path64 path, int j, int k, double angle) {
		if (deltaCallback != null) {
			// when deltaCallback is assigned, groupDelta won't be constant,
			// so the arc steps need recalculating for *every* vertex.
			SetArcSteps(groupDelta);
		}

		// an arc needing more steps than an int holds can't be built, so the offset fails
		final double steps = Math.ceil(stepsPerRad * Math.abs(angle)); // #448, #456
		if (!(steps <= Integer.MAX_VALUE)) {
			errorCode |= RANGE_ERROR;
		}

		// once the offset has failed its solution is dropped, so no further arc is worth
		// building
		if (errorCode != 0) {
			return;
		}
		final int stepCount = (int) steps;

		final Point64 pt = path.get(j);
		PointD offsetVec = new PointD(normals.get(k).x * groupDelta, normals.get(k).y * groupDelta);
		if (j == k) {
			offsetVec.negate();
		}
		pathOut.add(new Point64(pt.x + offsetVec.x, pt.y + offsetVec.y));
		for (int i = 1; i < stepCount; ++i) // ie 1 less than steps
		{
			offsetVec = new PointD(offsetVec.x * stepCos - stepSin * offsetVec.y, offsetVec.x * stepSin + offsetVec.y * stepCos);
			pathOut.add(new Point64(pt.x + offsetVec.x, pt.y + offsetVec.y));
		}
		pathOut.add(GetPerpendic(pt, normals.get(j)));
	}

	private void BuildNormals(Path64 path) {
		int cnt = path.size();
		normals.clear();
		if (cnt == 0) {
			return;
		}
		normals.ensureCapacity(cnt);

		for (int i = 0; i < cnt - 1; i++) {
			normals.add(GetUnitNormal(path.get(i), path.get(i + 1)));
		}
		normals.add(GetUnitNormal(path.get(cnt - 1), path.get(0)));
	}

	private void OffsetPoint(Group group, Path64 path, int j, int k) {
		if (path.get(j).equals(path.get(k))) {
			return;
		}

		// Let A = change in angle where edges join
		// A == 0: ie no change in angle (flat join)
		// A == PI: edges 'spike'
		// sin(A) < 0: right turning
		// cos(A) < 0: change in angle is more than 90 degree
		double sinA = InternalClipper.crossProduct(normals.get(j), normals.get(k));
		double cosA = InternalClipper.dotProduct(normals.get(j), normals.get(k));
		if (sinA > 1.0) {
			sinA = 1.0;
		} else if (sinA < -1.0) {
			sinA = -1.0;
		}

		// a failed group is dropped, so its callback isn't asked again
		if (deltaCallback != null && errorCode == 0) {
			groupDelta = deltaCallback.calculate(path, normals, j, k);
			if (group.isReversed) {
				groupDelta = -groupDelta;
			}
			groupDelta = CheckDelta(groupDelta);
		}
		if (Math.abs(groupDelta) <= TOLERANCE) {
			pathOut.add(path.get(j));
			return;
		}

		// A closed path loops at near reversals too, as no join type reliably cancels an
		// over-shrunk tip's inverted copy. There its points give the turn, since at an
		// exact reversal the normals' cross product can take either sign.
		final boolean concave;
		if (cosA > -0.999) {
			concave = sinA * groupDelta < 0;
		} else {
			concave = group.endType == EndType.Polygon
					&& InternalClipper.crossProductSign(path.get(k), path.get(j), path.get(j + 1 == path.size() ? 0 : j + 1)) * groupDelta < 0;
		}

		if (concave) { // test for concavity first (#593)
			// is concave
			// by far the simplest way to construct concave joins, especially those joining
			// very short segments, is to insert 3 points that produce negative regions.
			// These regions will be removed later by the finishing union operation. This is
			// also the best way to ensure that path reversals (ie over-shrunk paths) are
			// removed.
			pathOut.add(GetPerpendic(path.get(j), normals.get(k)));
			pathOut.add(path.get(j)); // (#405, #873, #916)
			pathOut.add(GetPerpendic(path.get(j), normals.get(j)));
		} else if (cosA > 0.999 && joinType != JoinType.Round) {
			// almost straight - less than 2.5 degree (#424, #482, #526 & #724)
			DoMiter(path, j, k, cosA);
		} else if (joinType == JoinType.Miter) {
			// miter unless the angle is sufficiently acute to exceed ML
			if (cosA > mitLimSqr - 1) {
				DoMiter(path, j, k, cosA);
			} else {
				DoSquare(path, j, k);
			}
		} else if (joinType == JoinType.Round) {
			DoRound(path, j, k, Math.atan2(sinA, cosA));
		} else if (joinType == JoinType.Bevel) {
			DoBevel(path, j, k);
		} else {
			DoSquare(path, j, k);
		}
	}

	private void OffsetPolygon(Group group, Path64 path) {
		final int cnt = path.size();
		pathOut = new Path64();
		final boolean shrinking = group.outerSign != 0 && delta < 0 && delta > -0x1p44 && deltaCallback == null;

		if ((!concaveCrossings && !shrinking) || cnt < 3) {
			int prev = cnt - 1;
			for (int i = 0; i < cnt; i++) {
				OffsetPoint(group, path, i, prev);
				prev = i;
			}
		} else {
			OffsetPolygonCrossings(group, path);
		}

		// a reversed group's outers come out negative, but the solution's outers are
		// always positive
		if (group.isReversed) {
			Collections.reverse(pathOut);
		}
		solution.add(pathOut);
	}

	private void OffsetPolygonCrossings(Group group, Path64 path) {
		// Before rounding, both incident strips cover a concave join's loop, so dropping
		// it leaves the region unchanged unless another path's offset winds there. The
		// reach sums stop two dropped loops relying on one strip.
		final int cnt = path.size();
		final double reachFirst = GetCrossingReach(path, 0, cnt - 1);
		double reachK = GetCrossingReach(path, cnt - 1, cnt - 2);
		double reachJ = reachFirst;

		for (int j = 0, k = cnt - 1; j < cnt; k = j, ++j) {
			final int next = (j + 1 == cnt) ? 0 : j + 1;
			final double reachNext = next != 0 ? GetCrossingReach(path, next, j) : reachFirst;

			if (reachJ > 0 && reachK + reachJ <= Distance(path.get(k), path.get(j)) && reachJ + reachNext <= Distance(path.get(j), path.get(next))) {
				DoMiter(path, j, k, InternalClipper.dotProduct(normals.get(j), normals.get(k)));
			} else {
				OffsetPoint(group, path, j, k);
			}

			reachK = reachJ;
			reachJ = reachNext;
		}
	}

	/**
	 * Returns how far each edge must reach past vertex j for its join to become the
	 * crossing of its offset edges, or 0 if it can't
	 */
	private double GetCrossingReach(Path64 path, int j, int k) {
		final double sinA = InternalClipper.crossProduct(normals.get(j), normals.get(k));
		final double cosA = InternalClipper.dotProduct(normals.get(j), normals.get(k));
		if (sinA * groupDelta >= 0 || cosA < 0) {
			return 0;
		}

		// when shrinking, only where rounding can move a tip across the other offset
		// edge. Rounding the crossing can still leave a sliver about a unit wide where a
		// shape is shrunk past its width.
		if (!concaveCrossings && Math.abs(groupDelta) * (1 - cosA) >= 2) {
			return 0;
		}

		// beyond this a double can't place the crossing, or the sweep its edges, to
		// within a unit
		final double limit = 0x1p52 - 2 * Math.abs(groupDelta);
		final int next = (j + 1 == path.size()) ? 0 : j + 1;
		if (!IsWithin(path.get(k), limit) || !IsWithin(path.get(j), limit) || !IsWithin(path.get(next), limit)) {
			return 0;
		}

		return Math.abs(groupDelta * sinA) + 1.0; // a unit for rounding
	}

	private static boolean IsWithin(Point64 pt, double limit) {
		return Math.abs((double) pt.x) < limit && Math.abs((double) pt.y) < limit;
	}

	private void OffsetOpenJoined(Group group, Path64 path) {
		OffsetPolygon(group, path);
		path = Clipper.reversePath(path);

		// rebuild normals
		Collections.reverse(normals);
		normals.add(normals.remove(0));
		for (PointD norm : normals) {
			norm.negate();
		}

		OffsetPolygon(group, path);
	}

	private void OffsetOpenPath(Group group, Path64 path, EndType endType) {
		// do the line start cap
		if (deltaCallback != null) {
			groupDelta = CheckDelta(deltaCallback.calculate(path, normals, 0, 0));
			if (errorCode != 0) {
				return;
			}
		}
		DoEndCap(path, 0, endType);

		// offset the left side going forward
		final int highI = path.size() - 1;
		for (int j = 1, k = 0; j < highI; k = j, ++j) {
			OffsetPoint(group, path, j, k);
		}

		// reverse normals ...
		for (int i = highI; i > 0; i--) {
			normals.set(i, new PointD(-normals.get(i - 1).x, -normals.get(i - 1).y));
		}
		normals.set(0, new PointD(normals.get(highI)));

		// a failed group is dropped, so its callback isn't asked again
		if (errorCode != 0) {
			return;
		}

		// do the line end cap
		if (deltaCallback != null) {
			groupDelta = CheckDelta(deltaCallback.calculate(path, normals, highI, highI));
			if (errorCode != 0) {
				return;
			}
		}
		DoEndCap(path, highI, endType);

		// offset the left side going back
		for (int j = highI - 1, k = highI; j > 0; k = j, --j) {
			OffsetPoint(group, path, j, k);
		}

		solution.add(pathOut);
	}

	private void DoEndCap(Path64 path, int j, EndType endType) {
		if (Math.abs(groupDelta) <= TOLERANCE) {
			pathOut.add(path.get(j));
			return;
		}
		switch (endType) {
			case Butt :
				DoBevel(path, j, j);
				break;
			case Round :
				DoRound(path, j, j, Math.PI);
				break;
			default :
				DoSquare(path, j, j);
				break;
		}
	}

	private void OffsetSinglePoint(Group group, Path64 path) {
		double pointDelta = (group.endType == EndType.Polygon) ? delta : Math.abs(delta);
		if (deltaCallback != null) {
			pointDelta = CheckDelta(deltaCallback.calculate(path, normals, 0, 0));
			if (errorCode != 0) {
				return;
			}
			groupDelta = group.isReversed ? -pointDelta : pointDelta;
		}

		// a point can only grow, so the caller's delta decides and not the group's
		// orientation
		if (pointDelta < 1) {
			return;
		}

		final double absDelta = Math.abs(groupDelta);
		final Point64 pt = path.get(0);

		// single vertex so build a circle or square ...
		if (group.joinType == JoinType.Round) {
			if (deltaCallback != null) {
				// DoRound may have left the arc steps of another path's delta
				SetArcSteps(groupDelta);
			}

			// a point's circle is held to the limit DoRound sets for an arc
			double steps = Math.ceil(stepsPerRad * 2 * Math.PI); // #617

			// clamping caps the circle, and ellipse()'s own count for 2 steps or fewer, as
			// it does an arc
			if (clampToRange) {
				steps = Math.min(steps > 2 ? steps : Math.PI * Math.sqrt(absDelta), CLAMPED_STEPS_PER_360);
			}
			if (!(steps <= Integer.MAX_VALUE)) {
				errorCode |= RANGE_ERROR;
				return;
			}
			pathOut = Clipper.ellipse(pt, absDelta, absDelta, (int) steps);

			// ellipse() returns nothing for a circle with too many steps to build, or one
			// reaching past MAX_COORD
			if (pathOut.isEmpty()) {
				if (!clampToRange) {
					errorCode |= RANGE_ERROR;
					return;
				}
				// each coordinate rounds as ellipse()'s would for a centre within 2^53, and
				// beyond it the origin's rounded circle is translated as integers, so a centre
				// near MAX_COORD keeps its precision
				for (PointD p : Clipper.ellipse(new PointD(), absDelta, absDelta, (int) steps)) {
					pathOut.add(new Point64(SaturatedSum(pt.x, p.x), SaturatedSum(pt.y, p.y)));
				}
			}
		} else {
			final long d = (long) Math.ceil(absDelta);
			pathOut = new Rect64(pt.x - d, pt.y - d, pt.x + d, pt.y + d).asPath();
		}
		solution.add(pathOut);
	}

	private void DoGroupOffset(Group group) {
		if (group.endType == EndType.Polygon) {
			// a straight path (2 points) can now also be 'polygon' offset
			// where the ends will be treated as (180 deg.) joins
			double d = (group.outerSign != 0) ? delta : Math.abs(delta);
			groupDelta = group.isReversed ? -d : d;
		} else {
			groupDelta = Math.abs(delta); // * 0.5
		}

		joinType = group.joinType;
		if (group.joinType == JoinType.Round || group.endType == EndType.Round) {
			SetArcSteps(groupDelta);
		}
		concaveCrossings = concaveCrossings && stepsPerRad * Math.PI >= 2;

		for (int i = 0; i < group.inPaths.size(); i++) {
			// a failed group is dropped, so its other paths aren't worth offsetting
			if (errorCode != 0) {
				return;
			}
			if (group.isStray(i)) {
				continue;
			}

			final Path64 p = group.inPaths.get(i);
			final int cnt = p.size();
			pathOut = new Path64();
			BuildNormals(p);

			if (cnt == 1) {
				OffsetSinglePoint(group, p);
				continue;
			}

			EndType endType = group.endType;
			if (cnt == 2 && endType == EndType.Joined) {
				endType = (group.joinType == JoinType.Round) ? EndType.Round : EndType.Square;
			}

			if (endType == EndType.Polygon) {
				// a path without area can only grow, so a negative delta erodes it to nothing
				final boolean flat = IsFlat(p);
				if (flat && deltaCallback == null && delta < 0) {
					continue;
				}

				OffsetPolygon(group, p);

				// a callback can grow some vertices and erode others, so keep only what grew,
				// unless the group failed
				if (flat && deltaCallback != null && errorCode == 0) {
					KeepGrownRegions();
				}
			} else if (endType == EndType.Joined) {
				OffsetOpenJoined(group, p);
			} else {
				OffsetOpenPath(group, p, endType);
			}
		}
	}

	private void KeepGrownRegions() {
		Paths64 subject = new Paths64();
		subject.add(solution.remove(solution.size() - 1));
		if (!FitToCoordRange(subject)) {
			return;
		}

		// growth is always wound positively, so a positive union removes the eroded
		// regions
		Clipper64 c = new Clipper64();
		c.setPreserveCollinear(preserveCollinear);
		c.addSubject(subject);
		Paths64 grown = new Paths64();
		c.execute(ClipType.Union, FillRule.Positive, grown);
		solution.addAll(grown);
	}

}
