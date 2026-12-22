package com.github.micycle1.clipper2.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.NavigableSet;
import java.util.TreeSet;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.Nullable;
import com.github.micycle1.clipper2.core.ClipType;
import com.github.micycle1.clipper2.core.FillRule;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.PathType;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.Rect64;

/**
 * Subject and Clip paths are passed to a Clipper object via AddSubject,
 * AddOpenSubject and AddClip methods. Clipping operations are then initiated by
 * calling Execute. And Execute can be called multiple times (ie with different
 * ClipTypes & FillRules) without having to reload these paths.
 */
abstract class ClipperBase {

	private ClipType cliptype = ClipType.NoClip;
	private FillRule fillrule = FillRule.EvenOdd;
	private Active actives = null;
	private Active sel = null;
	private List<LocalMinima> minimaList;
	private List<IntersectNode> intersectList;
	private List<Vertex> vertexList;
	private List<OutRec> outrecList;
	private NavigableSet<Long> scanlineSet;
	private List<HorzSegment> horzSegList;
	private List<HorzJoin> horzJoinList;
	private int currentLocMin;
	private long currentBotY;
	private boolean isSortedMinimaList;
	private boolean hasOpenPaths;
	private boolean usingPolytree;
	boolean succeeded;
	private boolean preserveCollinear;
	private boolean reverseSolution;
	/**
	 * Every active edge's curX is already TopX(topY). Set by DoIntersections and
	 * only valid for the DoTopOfScanbeam call that immediately follows it.
	 */
	private boolean curXAtTop;
	/**
	 * Edges ending at the top of the scanbeam, chained in AEL order through
	 * nextAtTop. Used only by the sorted-beam DoTopOfScanbeam that follows.
	 */
	private Active topEdges;
	private Active[] selOrder = new Active[0]; // indexed by AEL position
	private final List<SelWindow> selWindows = new ArrayList<>();
	private final List<SweepBand> sweepBands = new ArrayList<>();
	/**
	 * Ring vertex count at or below which building a {@link StripeIndex} does not
	 * pay off, so brute force is used instead. 64 is an empirical break-even.
	 */
	private int pipIndexThreshold = 64;

	/**
	 * Path data structure for clipping solutions.
	 */
	static class OutRec {

		int idx;
		@Nullable
		OutRec owner;
		@Nullable
		Active frontEdge;
		@Nullable
		Active backEdge;
		@Nullable
		OutPt pts;
		@Nullable
		PolyPathBase polypath;
		// both set by CheckBounds, so only when building a PolyTree
		@Nullable
		Rect64 bounds;
		@Nullable
		Path64 path;
		boolean isOpen;
		@Nullable
		public List<Integer> splits = null;
		@Nullable
		OutRec recursiveSplit;
		// a loop split off as a twist lies inside its owner, and is pending until judged
		boolean isTwist;
		boolean isPending;
		// the sweep's type for a ring it closed, until a split or redirect makes it
		// stale
		boolean isSweepRing;
		boolean isSweepOuter;
		// placed where the sweep nests it, so rings the sweep put beside it can share
		// its parent
		boolean nestsAsSweep;
		// joined into its owner before closing, so the sweep nests rings beside it as
		// beside its owner
		boolean isJoined;
		// emptied other than by a join, so its owner doesn't stand in for it
		boolean isDisposed;
		// lazily built during PolyTree nesting; only valid once pts is stable
		@Nullable
		StripeIndex pipIndex;
	}

	/**
	 * AEL positions [lo, hi), starting at edge 'first', whose curX order is broken.
	 * Edges outside every window are already in place.
	 */
	private static final class SelWindow {

		final int lo;
		final int hi;
		final long maxX;
		final Active first;

		SelWindow(int lo, int hi, long maxX, Active first) {
			this.lo = lo;
			this.hi = hi;
			this.maxX = maxX;
			this.first = first;
		}
	}

	/**
	 * A y range of input that the sweep crosses without the active edge list
	 * emptying.
	 */
	private static final class SweepBand {

		long top;
		long bottom;
		boolean isSmall = true;

		SweepBand(long y) {
			top = y;
			bottom = y;
		}
	}

	private static class HorzSegment {

		public @Nullable OutPt leftOp;
		public @Nullable OutPt rightOp;
		public boolean leftToRight;
		// no segment from this one on (once sorted) reaches further left than this
		long minX;

		public HorzSegment(OutPt op) {
			leftOp = op;
			rightOp = null;
			leftToRight = true;
		}
	}

	private static class HorzJoin {

		public @Nullable OutPt op1;
		public @Nullable OutPt op2;

		public HorzJoin(OutPt ltor, OutPt rtol) {
			op1 = ltor;
			op2 = rtol;
		}
	}

	static class Active {

		Point64 bot;
		Point64 top;
		long curX; // current (updated at every new scanline)
		double dx;
		int windDx; // 1 or -1 depending on winding direction
		int windCount;
		int windCount2; // winding count of the opposite polytype
		@Nullable
		OutRec outrec;
		// AEL: 'active edge list' (Vatti's AET - active edge table)
		// a linked list of all edges (from left to right) that are present
		// (or 'active') within the current scanbeam (a horizontal 'beam' that
		// sweeps from bottom to top over the paths in the clipping operation).
		@Nullable
		Active prevInAEL;
		@Nullable
		Active nextInAEL;
		@Nullable
		Active nextAtTop; // see topEdges
		@Nullable
		Active nextInSEL; // next horizontal waiting to be processed (see PushHorz)
		@Nullable
		Vertex vertexTop;
		LocalMinima localMin; // the bottom of an edge 'bound' (also Vatti)
		boolean isLeftBound;
		JoinWith joinWith = JoinWith.None;

	}

	private static class ClipperEngine {

		private static <T> void EnsureCapacity(List<T> list, int minCapacity) {
			if (list instanceof ArrayList<?>) {
				((ArrayList<T>) list).ensureCapacity(minCapacity);
			}
		}

		private static void AddLocMin(Vertex vert, PathType polytype, boolean isOpen, List<LocalMinima> minimaList) {
			// make sure the vertex is added only once ...
			if ((vert.flags & VertexFlags.LocalMin) != VertexFlags.None) {
				return;
			}
			vert.flags |= VertexFlags.LocalMin;

			LocalMinima lm = new LocalMinima(vert, polytype, isOpen);
			minimaList.add(lm);
		}

		private static void AddPathsToVertexList(Paths64 paths, PathType polytype, boolean isOpen, List<LocalMinima> minimaList, List<Vertex> vertexList) {
			int totalVertCnt = 0;
			for (Path64 path : paths) {
				totalVertCnt += path.size();
			}
			EnsureCapacity(vertexList, vertexList.size() + totalVertCnt);

			for (Path64 path : paths) {
				Vertex v0 = null, prevV = null, currV;
				int cnt = 0;
				for (Point64 pt : path) {
					if (v0 == null) {
						// points are mutable, so copy them (later edits to the input mustn't matter)
						v0 = new Vertex(new Point64(pt), VertexFlags.None, null);
						vertexList.add(v0);
						prevV = v0;
						cnt++;
					} else if (prevV.pt.opNotEquals(pt)) { // ie skips duplicates
						currV = new Vertex(new Point64(pt), VertexFlags.None, prevV);
						vertexList.add(currV);
						prevV.next = currV;
						prevV = currV;
						cnt++;
					}
				}
				if (prevV == null || prevV.prev == null) {
					continue;
				}
				if (!isOpen && v0.pt.opEquals(prevV.pt)) {
					prevV = prevV.prev;
				}
				prevV.next = v0;
				v0.prev = prevV;
				if (!isOpen && cnt == 2) {
					continue;
				}

				// OK, we have a valid path
				boolean goingup, goingup0;
				if (isOpen) {
					currV = v0.next;
					while (v0 != currV && currV.pt.y == v0.pt.y) {
						currV = currV.next;
					}
					goingup = currV.pt.y <= v0.pt.y;
					if (goingup) {
						v0.flags = VertexFlags.OpenStart;
						AddLocMin(v0, polytype, true, minimaList);
					} else {
						v0.flags = VertexFlags.OpenStart | VertexFlags.LocalMax;
					}
				} else { // closed path
					prevV = v0.prev;
					while (!v0.equals(prevV) && prevV.pt.y == v0.pt.y) {
						prevV = prevV.prev;
					}
					if (v0.equals(prevV)) {
						continue; // only open paths can be completely flat
					}
					goingup = prevV.pt.y > v0.pt.y;
				}

				goingup0 = goingup;
				prevV = v0;
				currV = v0.next;
				while (!v0.equals(currV)) {
					if (currV.pt.y > prevV.pt.y && goingup) {
						prevV.flags |= VertexFlags.LocalMax;
						goingup = false;
					} else if (currV.pt.y < prevV.pt.y && !goingup) {
						goingup = true;
						AddLocMin(prevV, polytype, isOpen, minimaList);
					}
					prevV = currV;
					currV = currV.next;
				}

				if (isOpen) {
					prevV.flags |= VertexFlags.OpenEnd;
					if (goingup) {
						prevV.flags |= VertexFlags.LocalMax;
					} else {
						AddLocMin(prevV, polytype, isOpen, minimaList);
					}
				} else if (goingup != goingup0) {
					if (goingup0) {
						AddLocMin(prevV, polytype, false, minimaList);
					} else {
						prevV.flags = prevV.flags | VertexFlags.LocalMax;
					}
				}
			}
		}

	}

	public class ReuseableDataContainer64 {

		private final List<LocalMinima> minimaList;
		private final List<Vertex> vertexList;

		/**
		 * Creates an empty container for reusable subject and clip path data.
		 */
		public ReuseableDataContainer64() {
			minimaList = new ArrayList<>();
			vertexList = new ArrayList<>();
		}

		/**
		 * Removes all cached path data from this container.
		 */
		public void clear() {
			minimaList.clear();
			vertexList.clear();
		}

		/**
		 * Adds paths that can later be loaded into a {@link Clipper64} instance via
		 * {@link Clipper64#addReuseableData(ReuseableDataContainer64)}.
		 *
		 * @param paths the paths to cache
		 * @param pt the role these paths will play in the clipping operation
		 * @param isOpen whether the cached paths should be treated as open paths
		 */
		public void addPaths(Paths64 paths, PathType pt, boolean isOpen) {
			ClipperEngine.AddPathsToVertexList(paths, pt, isOpen, minimaList, vertexList);
		}
	}

	/**
	 * Vertex data structure for clipping solutions
	 */
	static class OutPt {

		Point64 pt;
		@Nullable
		OutPt next;
		OutPt prev;
		OutRec outrec;
		@Nullable
		HorzSegment horz;

		OutPt(Point64 pt, OutRec outrec) {
			this.pt = pt;
			this.outrec = outrec;
			next = this;
			prev = this;
			horz = null;
		}

	}

	enum JoinWith {
		None, Left, Right
	}

	enum HorzPosition {
		Bottom, Middle, Top
	}

	/**
	 * A structure representing 2 intersecting edges. Intersections must be sorted
	 * so they are processed from the largest y coordinates to the smallest while
	 * keeping edges adjacent.
	 */
	static final class IntersectNode {

		final Point64 pt;
		final Active edge1;
		final Active edge2;

		IntersectNode(Point64 pt, Active edge1, Active edge2) {
			this.pt = pt;
			this.edge1 = edge1;
			this.edge2 = edge2;
		}
	}

	/**
	 * Vertex: a pre-clipping data structure. It is used to separate polygons into
	 * ascending and descending 'bounds' (or sides) that start at local minima and
	 * ascend to a local maxima, before descending again.
	 */
	static class Vertex {

		Point64 pt;
		@Nullable
		Vertex next;
		@Nullable
		Vertex prev;
		int flags;

		Vertex(Point64 pt, int flags, Vertex prev) {
			this.pt = pt;
			this.flags = flags;
			next = null;
			this.prev = prev;
		}
	}

	static class VertexFlags {

		static final int None = 0;
		static final int OpenStart = 1;
		static final int OpenEnd = 2;
		static final int LocalMax = 4;
		static final int LocalMin = 8;

	}

	/**
	 * Creates a new clipping engine with {@linkplain #setPreserveCollinear(boolean)
	 * collinear preservation} enabled by default.
	 */
	protected ClipperBase() {
		minimaList = new ArrayList<>();
		intersectList = new ArrayList<>();
		vertexList = new ArrayList<>();
		outrecList = new ArrayList<>();
		scanlineSet = new TreeSet<>();
		horzSegList = new ArrayList<>();
		horzJoinList = new ArrayList<>();
		setPreserveCollinear(true);
	}

	/**
	 * Returns whether collinear vertices are preserved in closed-path solutions.
	 *
	 * @return {@code true} when collinear vertices are preserved where possible
	 */
	public final boolean getPreserveCollinear() {
		return preserveCollinear;
	}

	/**
	 * When adjacent edges are collinear in closed path solutions, the common vertex
	 * can safely be removed to simplify the solution without altering path shape.
	 * However, because some users prefer to retain these common vertices, this
	 * feature is optional. Nevertheless, when adjacent edges in solutions are
	 * collinear and also create a 'spike' by overlapping, the vertex creating the
	 * spike will be removed irrespective of the PreserveCollinear setting. This
	 * property is enabled by default.
	 */
	public final void setPreserveCollinear(boolean value) {
		preserveCollinear = value;
	}

	/**
	 * Returns whether solution path orientation is reversed before being output.
	 *
	 * @return {@code true} when closed and open solution paths are returned in
	 *         reverse order
	 */
	public final boolean getReverseSolution() {
		return reverseSolution;
	}

	/**
	 * Sets whether generated solution paths should use the reverse orientation.
	 *
	 * @param value {@code true} to reverse the orientation of generated paths
	 */
	public final void setReverseSolution(boolean value) {
		reverseSolution = value;
	}

	/**
	 * Sets the ring size above which PolyTree nesting uses a {@link StripeIndex}.
	 * For testing: a high value forces brute-force nesting, a low one forces stripe
	 * indexing.
	 */
	final void setPipIndexThreshold(int value) {
		pipIndexThreshold = value;
	}

	private static boolean IsOdd(int val) {
		return ((val & 1) != 0);
	}

	private static boolean IsHotEdge(Active ae) {
		return ae.outrec != null;
	}

	private static boolean IsOpen(Active ae) {
		return ae.localMin.isOpen;
	}

	private static boolean IsOpenEnd(Active ae) {
		return ae.localMin.isOpen && IsOpenEnd(ae.vertexTop);
	}

	private static boolean IsOpenEnd(Vertex v) {
		return (v.flags & (VertexFlags.OpenStart | VertexFlags.OpenEnd)) != VertexFlags.None;
	}

	private static Active GetPrevHotEdge(Active ae) {
		Active prev = ae.prevInAEL;
		while (prev != null && (IsOpen(prev) || !IsHotEdge(prev))) {
			prev = prev.prevInAEL;
		}
		return prev;
	}

	private static boolean IsFront(Active ae) {
		return (ae == ae.outrec.frontEdge);
	}

	private static double GetDx(Point64 pt1, Point64 pt2) {
		/*-
		 *  Dx:                             0(90deg)                                    *
		 *                                  |                                           *
		 *               +inf (180deg) <--- o --. -inf (0deg)                           *
		 *******************************************************************************/
		double dy = pt2.y - pt1.y;
		if (dy != 0) {
			return (pt2.x - pt1.x) / dy;
		}
		if (pt2.x > pt1.x) {
			return Double.NEGATIVE_INFINITY;
		}
		return Double.POSITIVE_INFINITY;
	}

	private static long TopX(Active ae, long currentY) {
		if ((currentY == ae.top.y) || (ae.top.x == ae.bot.x)) {
			return ae.top.x;
		}
		if (currentY == ae.bot.y) {
			return ae.bot.x;
		}
		return ae.bot.x + (long) Math.rint(ae.dx * (currentY - ae.bot.y));
	}

	private static boolean IsHorizontal(Active ae) {
		return (ae.top.y == ae.bot.y);
	}

	private static boolean IsHeadingRightHorz(Active ae) {
		return Double.NEGATIVE_INFINITY == ae.dx;
	}

	private static boolean IsHeadingLeftHorz(Active ae) {
		return Double.POSITIVE_INFINITY == ae.dx;
	}

	private static PathType GetPolyType(Active ae) {
		return ae.localMin.polytype;
	}

	private static boolean IsSamePolyType(Active ae1, Active ae2) {
		return ae1.localMin.polytype == ae2.localMin.polytype;
	}

	private static void SetDx(Active ae) {
		ae.dx = GetDx(ae.bot, ae.top);
	}

	private static Vertex NextVertex(Active ae) {
		if (ae.windDx > 0) {
			return ae.vertexTop.next;
		}
		return ae.vertexTop.prev;
	}

	private static Vertex PrevPrevVertex(Active ae) {
		if (ae.windDx > 0) {
			return ae.vertexTop.prev.prev;
		}
		return ae.vertexTop.next.next;
	}

	private static boolean IsMaxima(Vertex vertex) {
		return ((vertex.flags & VertexFlags.LocalMax) != VertexFlags.None);
	}

	private static boolean IsMaxima(Active ae) {
		return IsMaxima(ae.vertexTop);
	}

	private Active GetMaximaPair(Active ae) {
		Active ae2 = null;
		ae2 = ae.nextInAEL;
		while (ae2 != null) {
			if (ae2.vertexTop == ae.vertexTop) {
				return ae2; // Found!
			}
			// on a sorted beam the pair can't be beyond the maxima (otherwise curX may be
			// out of order)
			if (curXAtTop && ae2.curX > ae.top.x) {
				return null;
			}
			ae2 = ae2.nextInAEL;
		}
		return null;
	}

	private static @Nullable Vertex GetCurrYMaximaVertex_Open(Active ae) {
		@Nullable
		Vertex result = ae.vertexTop;
		if (ae.windDx > 0) {
			while (result.next.pt.y == result.pt.y && ((result.flags & (VertexFlags.OpenEnd | VertexFlags.LocalMax)) == VertexFlags.None)) {
				result = result.next;
			}
		} else {
			while (result.prev.pt.y == result.pt.y && ((result.flags & (VertexFlags.OpenEnd | VertexFlags.LocalMax)) == VertexFlags.None)) {
				result = result.prev;
			}
		}
		if (!IsMaxima(result)) {
			result = null; // not a maxima
		}
		return result;
	}

	private static Vertex GetCurrYMaximaVertex(Active ae) {
		Vertex result = ae.vertexTop;
		if (ae.windDx > 0) {
			while (result.next.pt.y == result.pt.y) {
				result = result.next;
			}
		} else {
			while (result.prev.pt.y == result.pt.y) {
				result = result.prev;
			}
		}
		if (!IsMaxima(result)) {
			result = null; // not a maxima
		}
		return result;
	}

	private static void SetSides(OutRec outrec, Active startEdge, Active endEdge) {
		outrec.frontEdge = startEdge;
		outrec.backEdge = endEdge;
	}

	private static void SwapOutrecs(Active ae1, Active ae2) {
		OutRec or1 = ae1.outrec; // at least one edge has
		OutRec or2 = ae2.outrec; // an assigned outrec
		if (or1 == or2) {
			Active ae = or1.frontEdge;
			or1.frontEdge = or1.backEdge;
			or1.backEdge = ae;
			return;
		}

		if (or1 != null) {
			if (ae1 == or1.frontEdge) {
				or1.frontEdge = ae2;
			} else {
				or1.backEdge = ae2;
			}
		}

		if (or2 != null) {
			if (ae2 == or2.frontEdge) {
				or2.frontEdge = ae1;
			} else {
				or2.backEdge = ae1;
			}
		}

		ae1.outrec = or2;
		ae2.outrec = or1;
	}

	private static void SetOwner(OutRec outrec, OutRec newOwner) {
		// precondition1: newOwner is never null
		OutRec owner = GetRealOutRec(newOwner.owner);
		if (owner != newOwner.owner) {
			newOwner.owner = owner;
			newOwner.isSweepRing = false;
		}

		// make sure that outrec isn't an owner of newOwner
		if (!IsValidOwner(outrec, newOwner)) {
			newOwner.owner = outrec.owner;
			newOwner.isSweepRing = false;
		}
		outrec.owner = newOwner;
	}

	private static double area(OutPt op) {
		// https://en.wikipedia.org/wiki/Shoelaceformula
		double area = 0.0;
		OutPt op2 = op;
		do {
			area += (double) (op2.prev.pt.y + op2.pt.y) * (op2.prev.pt.x - op2.pt.x);
			op2 = op2.next;
		} while (op2 != op);
		return area * 0.5;
	}

	private static double AreaTriangle(Point64 pt1, Point64 pt2, Point64 pt3) {
		return (double) (pt3.y + pt1.y) * (pt3.x - pt1.x) + (double) (pt1.y + pt2.y) * (pt1.x - pt2.x) + (double) (pt2.y + pt3.y) * (pt2.x - pt3.x);
	}

	private static OutRec GetRealOutRec(OutRec outRec) {
		while ((outRec != null) && (outRec.pts == null)) {
			outRec = outRec.owner;
		}
		return outRec;
	}

	private static boolean IsValidOwner(OutRec outRec, OutRec testOwner) {
		while ((testOwner != null) && (testOwner != outRec)) {
			testOwner = testOwner.owner;
		}
		return testOwner == null;
	}

	private static void UncoupleOutRec(Active ae) {
		OutRec outrec = ae.outrec;
		if (outrec == null) {
			return;
		}
		outrec.frontEdge.outrec = null;
		outrec.backEdge.outrec = null;
		outrec.frontEdge = null;
		outrec.backEdge = null;
	}

	private static boolean OutrecIsAscending(Active hotEdge) {
		return (hotEdge == hotEdge.outrec.frontEdge);
	}

	private static void SwapFrontBackSides(OutRec outrec) {
		// while this proc. is needed for open paths
		// it's almost never needed for closed paths
		Active ae2 = outrec.frontEdge;
		outrec.frontEdge = outrec.backEdge;
		outrec.backEdge = ae2;
		outrec.pts = outrec.pts.next;
	}

	private static boolean EdgesAdjacentInAEL(IntersectNode inode) {
		return (inode.edge1.nextInAEL == inode.edge2) || (inode.edge1.prevInAEL == inode.edge2);
	}

	/**
	 * Clears the current solution state while leaving the loaded subject and clip
	 * paths unchanged.
	 */
	protected final void ClearSolutionOnly() {
		actives = null;
		sel = null;
		topEdges = null;
		selOrder = new Active[0];
		selWindows.clear();
		sweepBands.clear();
		scanlineSet.clear();
		DisposeIntersectNodes();
		outrecList.clear();
		horzSegList.clear();
		horzJoinList.clear();
	}

	/**
	 * Removes all loaded paths together with any current solution state.
	 */
	public final void clear() {
		ClearSolutionOnly();
		minimaList.clear();
		vertexList.clear();
		currentLocMin = 0;
		isSortedMinimaList = false;
		hasOpenPaths = false;
	}

	/**
	 * Prepares the loaded input paths so another clipping operation can be executed.
	 */
	protected final void Reset() {
		if (!isSortedMinimaList) {
			minimaList.sort((locMin1, locMin2) -> {
				final Point64 pt1 = locMin1.vertex.pt, pt2 = locMin2.vertex.pt;
				return pt1.y != pt2.y ? Long.compare(pt2.y, pt1.y) : Long.compare(pt1.x, pt2.x);
			});
			isSortedMinimaList = true;
		}
		// the local minima aren't added to scanlineSet since they're already sorted,
		// instead PopScanline() merges them with scanlineSet

		currentBotY = 0;
		currentLocMin = 0;
		actives = null;
		sel = null;
		succeeded = true;
	}

	/**
	 * @deprecated Has been inlined in Java version since function is much simpler
	 */
	@SuppressWarnings("unused")
	@Deprecated
	private void InsertScanline(long y) {
		scanlineSet.add(y);
	}

	private boolean HasScanline() {
		return currentLocMin < minimaList.size() || !scanlineSet.isEmpty();
	}

	/**
	 * Returns the next scanline, which is the larger of the next local minima's y
	 * and the largest in scanlineSet. A y that comes from a local minima isn't
	 * consumed here. It stays pending until PopLocalMinima, so
	 * InsertLocalMinimaIntoAEL must run before the next pop.
	 */
	private long PopScanline() {
		if (currentLocMin == minimaList.size()) {
			return scanlineSet.pollLast();
		}
		final long locMinY = minimaList.get(currentLocMin).vertex.pt.y;
		if (scanlineSet.isEmpty() || scanlineSet.last() < locMinY) {
			return locMinY;
		}
		return scanlineSet.pollLast();
	}

	private boolean HasLocMinAtY(long y) {
		return (currentLocMin < minimaList.size() && minimaList.get(currentLocMin).vertex.pt.y == y);
	}

	private LocalMinima PopLocalMinima() {
		return minimaList.get(currentLocMin++);
	}

	/**
	 * Adds a closed subject path.
	 *
	 * @param path the path to add
	 */
	public final void addSubject(Path64 path) {
		addPath(path, PathType.Subject);
	}

	/**
	 * Adds one or more closed subject paths (polygons) to the Clipper object.
	 */
	public final void addSubject(Paths64 paths) {
		paths.forEach(path -> addPath(path, PathType.Subject));
	}

	/**
	 * Adds one or more open subject paths (polylines) to the Clipper object.
	 */
	public final void addOpenSubject(Path64 path) {
		addPath(path, PathType.Subject, true);
	}

	/**
	 * Adds one or more open subject paths (polylines) to the Clipper object.
	 *
	 * @param paths the open subject paths to add
	 */
	public final void addOpenSubject(Paths64 paths) {
		paths.forEach(path -> addPath(path, PathType.Subject, true));
	}

	/**
	 * Adds one or more clip polygons to the Clipper object.
	 */
	public final void addClip(Path64 path) {
		addPath(path, PathType.Clip);
	}

	/**
	 * Adds one or more clip polygons to the Clipper object.
	 *
	 * @param paths the clip polygons to add
	 */
	public final void addClip(Paths64 paths) {
		paths.forEach(path -> addPath(path, PathType.Clip));
	}

	/**
	 * Adds a path as either a subject or clip polygon.
	 *
	 * @param path the path to add
	 * @param polytype the role the path will play in the clipping operation
	 */
	public final void addPath(Path64 path, PathType polytype) {
		addPath(path, polytype, false);
	}

	/**
	 * Adds a path as either a closed polygon or an open path.
	 *
	 * @param path the path to add
	 * @param polytype the role the path will play in the clipping operation
	 * @param isOpen {@code true} when the path should be treated as open
	 */
	public final void addPath(Path64 path, PathType polytype, boolean isOpen) {
		Paths64 tmp = new Paths64();
		tmp.add(path);
		addPaths(tmp, polytype, isOpen);
	}

	/**
	 * Adds multiple closed subject or clip polygons.
	 *
	 * @param paths the paths to add
	 * @param polytype the role the paths will play in the clipping operation
	 */
	public final void addPaths(Paths64 paths, PathType polytype) {
		addPaths(paths, polytype, false);
	}

	/**
	 * Adds multiple subject or clip paths.
	 *
	 * @param paths the paths to add
	 * @param polytype the role the paths will play in the clipping operation
	 * @param isOpen {@code true} when the paths should be treated as open
	 */
	public final void addPaths(Paths64 paths, PathType polytype, boolean isOpen) {
		if (isOpen) {
			hasOpenPaths = true;
		}
		isSortedMinimaList = false;
		ClipperEngine.AddPathsToVertexList(paths, polytype, isOpen, minimaList, vertexList);
	}

	/**
	 * Loads preprocessed path data created in a {@link ReuseableDataContainer64}.
	 * Reusing cached data avoids rebuilding the internal vertex structures when the
	 * same inputs are clipped repeatedly.
	 *
	 * @param reuseableData cached path data to load
	 */
	protected void addReuseableData(ReuseableDataContainer64 reuseableData) {
		vertexList.addAll(reuseableData.vertexList); // for getBounds()
		if (reuseableData.minimaList.isEmpty()) {
			return;
		}
		// nb: reuseableData will continue to own the vertices, so it's important
		// that the reuseableData object isn't destroyed before the Clipper object
		// that's using the data.
		isSortedMinimaList = false;
		for (LocalMinima lm : reuseableData.minimaList) {
			minimaList.add(new LocalMinima(lm.vertex, lm.polytype, lm.isOpen));
			if (lm.isOpen) {
				hasOpenPaths = true;
			}
		}
	}

	private boolean IsContributingClosed(Active ae) {
		switch (fillrule) {
			case Positive :
				if (ae.windCount != 1) {
					return false;
				}
				break;
			case Negative :
				if (ae.windCount != -1) {
					return false;
				}
				break;
			case NonZero :
				if (Math.abs(ae.windCount) != 1) {
					return false;
				}
				break;
			case EvenOdd :
				break;
		}

		switch (cliptype) {
			case Intersection :
				switch (fillrule) {
					case Positive :
						return ae.windCount2 > 0;
					case Negative :
						return ae.windCount2 < 0;
					default :
						return ae.windCount2 != 0;
				}
			case Union :
				switch (fillrule) {
					case Positive :
						return ae.windCount2 <= 0;
					case Negative :
						return ae.windCount2 >= 0;
					default :
						return ae.windCount2 == 0;
				}

			case Difference :
				boolean result;
				switch (fillrule) {
					case Positive :
						result = ae.windCount2 <= 0;
						break;
					case Negative :
						result = ae.windCount2 >= 0;
						break;
					default :
						result = ae.windCount2 == 0;
						break;
				}
				return (GetPolyType(ae) == PathType.Subject) == result;
			case Xor :
				return true; // XOr is always contributing unless open
			default :
				return false;
		}
	}

	private boolean IsContributingOpen(Active ae) {
		boolean isInClip, isInSubj;
		switch (fillrule) {
			case Positive :
				isInSubj = ae.windCount > 0;
				isInClip = ae.windCount2 > 0;
				break;
			case Negative :
				isInSubj = ae.windCount < 0;
				isInClip = ae.windCount2 < 0;
				break;
			default :
				isInSubj = ae.windCount != 0;
				isInClip = ae.windCount2 != 0;
				break;
		}

		switch (cliptype) {
			case Intersection :
				return isInClip;
			case Union :
				return !isInSubj && !isInClip;
			default :
				return !isInClip;
		}
	}

	private void SetWindCountForClosedPathEdge(Active ae) {
		/*
		 * Wind counts refer to polygon regions not edges, so here an edge's WindCnt
		 * indicates the higher of the wind counts for the two regions touching the
		 * edge. (nb: Adjacent regions can only ever have their wind counts differ by
		 * one. Also, open paths have no meaningful wind directions or counts.)
		 */

		Active ae2 = ae.prevInAEL;
		// find the nearest closed path edge of the same PolyType in AEL (heading left)
		PathType pt = GetPolyType(ae);
		while (ae2 != null && (GetPolyType(ae2) != pt || IsOpen(ae2))) {
			ae2 = ae2.prevInAEL;
		}

		if (ae2 == null) {
			ae.windCount = ae.windDx;
			ae2 = actives;
		} else if (fillrule == FillRule.EvenOdd) {
			ae.windCount = ae.windDx;
			ae.windCount2 = ae2.windCount2;
			ae2 = ae2.nextInAEL;
		} else {
			// NonZero, positive, or negative filling here ...
			// when e2's WindCnt is in the SAME direction as its WindDx,
			// then polygon will fill on the right of 'e2' (and 'e' will be inside)
			// nb: neither e2.WindCnt nor e2.WindDx should ever be 0.
			if (ae2.windCount * ae2.windDx < 0) {
				// opposite directions so 'ae' is outside 'ae2' ...
				if (Math.abs(ae2.windCount) > 1) {
					// outside prev poly but still inside another.
					if (ae2.windDx * ae.windDx < 0) {
						// reversing direction so use the same WC
						ae.windCount = ae2.windCount;
					} else {
						// otherwise keep 'reducing' the WC by 1 (i.e. towards 0) ...
						ae.windCount = ae2.windCount + ae.windDx;
					}
				} else {
					// now outside all polys of same polytype so set own WC ...
					ae.windCount = (IsOpen(ae) ? 1 : ae.windDx);
				}
			} else // 'ae' must be inside 'ae2'
			if (ae2.windDx * ae.windDx < 0) {
				// reversing direction so use the same WC
				ae.windCount = ae2.windCount;
			} else {
				// otherwise keep 'increasing' the WC by 1 (i.e. away from 0) ...
				ae.windCount = ae2.windCount + ae.windDx;
			}

			ae.windCount2 = ae2.windCount2;
			ae2 = ae2.nextInAEL; // i.e. get ready to calc WindCnt2
		}

		// update windCount2 ...
		if (fillrule == FillRule.EvenOdd) {
			while (!ae2.equals(ae)) {
				if (GetPolyType(ae2) != pt && !IsOpen(ae2)) {
					ae.windCount2 = (ae.windCount2 == 0 ? 1 : 0);
				}
				ae2 = ae2.nextInAEL;
			}
		} else {
			while (!ae2.equals(ae)) {
				if (GetPolyType(ae2) != pt && !IsOpen(ae2)) {
					ae.windCount2 += ae2.windDx;
				}
				ae2 = ae2.nextInAEL;
			}
		}
	}

	private void SetWindCountForOpenPathEdge(Active ae) {
		Active ae2 = actives;
		if (fillrule == FillRule.EvenOdd) {
			int cnt1 = 0, cnt2 = 0;
			while (!ae2.equals(ae)) {
				if (GetPolyType(ae2) == PathType.Clip) {
					cnt2++;
				} else if (!IsOpen(ae2)) {
					cnt1++;
				}
				ae2 = ae2.nextInAEL;
			}

			ae.windCount = (IsOdd(cnt1) ? 1 : 0);
			ae.windCount2 = (IsOdd(cnt2) ? 1 : 0);
		} else {
			while (!ae2.equals(ae)) {
				if (GetPolyType(ae2) == PathType.Clip) {
					ae.windCount2 += ae2.windDx;
				} else if (!IsOpen(ae2)) {
					ae.windCount += ae2.windDx;
				}
				ae2 = ae2.nextInAEL;
			}
		}
	}

	private static boolean IsValidAelOrder(Active resident, Active newcomer) {
		if (newcomer.curX != resident.curX) {
			return newcomer.curX > resident.curX;
		}

		// get the turning direction a1.top, a2.bot, a2.top
		int d = InternalClipper.crossProductSign(resident.top, newcomer.bot, newcomer.top);
		if (d != 0) {
			return (d < 0);
		}

		// edges must be collinear to get here

		// for starting open paths, place them according to
		// the direction they're about to turn
		if (!IsMaxima(resident) && (resident.top.y > newcomer.top.y)) {
			return InternalClipper.crossProductSign(newcomer.bot, resident.top, NextVertex(resident).pt) <= 0;
		}

		if (!IsMaxima(newcomer) && (newcomer.top.y > resident.top.y)) {
			return InternalClipper.crossProductSign(newcomer.bot, newcomer.top, NextVertex(newcomer).pt) >= 0;
		}

		long y = newcomer.bot.y;
		boolean newcomerIsLeft = newcomer.isLeftBound;

		if (resident.bot.y != y || resident.localMin.vertex.pt.y != y) {
			return newcomer.isLeftBound;
		}
		// resident must also have just been inserted
		if (resident.isLeftBound != newcomerIsLeft) {
			return newcomerIsLeft;
		}
		if (InternalClipper.isCollinear(PrevPrevVertex(resident).pt, resident.bot, resident.top)) {
			return true;
		}
		// compare turning direction of the alternate bound
		return (InternalClipper.crossProductSign(PrevPrevVertex(resident).pt, newcomer.bot, PrevPrevVertex(newcomer).pt) > 0) == newcomerIsLeft;
	}

	/**
	 * finger is the left bound inserted just before ae at the same y. The scan
	 * resumes there when it and its predecessor lie strictly left of ae, since only
	 * a skipped join partner can precede the finger with a larger curX.
	 */
	private void InsertLeftEdge(Active ae, @Nullable Active finger) {
		Active ae2;

		if (actives == null) {
			ae.prevInAEL = null;
			ae.nextInAEL = null;
			actives = ae;
		} else if (!IsValidAelOrder(actives, ae)) {
			ae.prevInAEL = null;
			ae.nextInAEL = actives;
			actives.prevInAEL = ae;
			actives = ae;
		} else {
			ae2 = actives;
			if (finger != null && finger.curX < ae.curX && (finger.prevInAEL == null || finger.prevInAEL.curX < ae.curX)) {
				ae2 = finger;
			}
			while (ae2.nextInAEL != null && IsValidAelOrder(ae2.nextInAEL, ae)) {
				ae2 = ae2.nextInAEL;
			}
			// don't separate joined edges
			if (ae2.joinWith == JoinWith.Right) {
				ae2 = ae2.nextInAEL;
			}
			ae.nextInAEL = ae2.nextInAEL;
			if (ae2.nextInAEL != null) {
				ae2.nextInAEL.prevInAEL = ae;
			}
			ae.prevInAEL = ae2;
			ae2.nextInAEL = ae;
		}
	}

	private /* static */ void InsertRightEdge(Active ae, Active ae2) {
		ae2.nextInAEL = ae.nextInAEL;
		if (ae.nextInAEL != null) {
			ae.nextInAEL.prevInAEL = ae2;
		}
		ae2.prevInAEL = ae;
		ae.nextInAEL = ae2;
	}

	private void InsertLocalMinimaIntoAEL(long botY) {
		LocalMinima localMinima;
		Active leftBound, rightBound = null;
		Active finger = null;
		// Add any local minima (if any) at BotY ...
		// NB horizontal local minima edges should contain locMin.vertex.prev
		while (HasLocMinAtY(botY)) {
			localMinima = PopLocalMinima();
			if ((localMinima.vertex.flags & VertexFlags.OpenStart) != VertexFlags.None) {
				leftBound = null;
			} else {
				leftBound = new Active();
				leftBound.bot = localMinima.vertex.pt;
				leftBound.curX = localMinima.vertex.pt.x;
				leftBound.windDx = -1;
				leftBound.vertexTop = localMinima.vertex.prev;
				leftBound.top = localMinima.vertex.prev.pt;
				leftBound.outrec = null;
				leftBound.localMin = localMinima;
				SetDx(leftBound);
			}

			if ((localMinima.vertex.flags & VertexFlags.OpenEnd) != VertexFlags.None) {
				rightBound = null;
			} else {
				rightBound = new Active();
				rightBound.bot = localMinima.vertex.pt;
				rightBound.curX = localMinima.vertex.pt.x;
				rightBound.windDx = 1;
				rightBound.vertexTop = localMinima.vertex.next;
				rightBound.top = localMinima.vertex.next.pt;
				rightBound.outrec = null;
				rightBound.localMin = localMinima;
				SetDx(rightBound);
			}

			// Currently LeftB is just the descending bound and RightB is the ascending.
			// Now if the LeftB isn't on the left of RightB then we need swap them.
			if (leftBound != null && rightBound != null) {
				if (IsHorizontal(leftBound)) {
					if (IsHeadingRightHorz(leftBound)) {
						Active tmp = leftBound;
						leftBound = rightBound;
						rightBound = tmp;
					}
				} else if (IsHorizontal(rightBound)) {
					if (IsHeadingLeftHorz(rightBound)) {
						Active tmp = leftBound;
						leftBound = rightBound;
						rightBound = tmp;
					}
				} else if (leftBound.dx < rightBound.dx) {
					Active tmp = leftBound;
					leftBound = rightBound;
					rightBound = tmp;
				}
				// so when leftBound has windDx == 1, the polygon will be oriented
				// counter-clockwise in Cartesian coords (clockwise with inverted y).
			} else if (leftBound == null) {
				leftBound = rightBound;
				rightBound = null;
			}

			boolean contributing;
			leftBound.isLeftBound = true;
			InsertLeftEdge(leftBound, finger);
			finger = leftBound;

			if (IsOpen(leftBound)) {
				SetWindCountForOpenPathEdge(leftBound);
				contributing = IsContributingOpen(leftBound);
			} else {
				SetWindCountForClosedPathEdge(leftBound);
				contributing = IsContributingClosed(leftBound);
			}

			if (rightBound != null) {
				rightBound.windCount = leftBound.windCount;
				rightBound.windCount2 = leftBound.windCount2;
				InsertRightEdge(leftBound, rightBound); ///////

				if (contributing) {
					AddLocalMinPoly(leftBound, rightBound, leftBound.bot, true);
					if (!IsHorizontal(leftBound)) {
						CheckJoinLeft(leftBound, leftBound.bot);
					}
				}

				while (rightBound.nextInAEL != null && IsValidAelOrder(rightBound.nextInAEL, rightBound)) {
					IntersectEdges(rightBound, rightBound.nextInAEL, rightBound.bot);
					SwapPositionsInAEL(rightBound, rightBound.nextInAEL);
				}

				if (IsHorizontal(rightBound)) {
					PushHorz(rightBound);
				} else {
					CheckJoinRight(rightBound, rightBound.bot);
					scanlineSet.add(rightBound.top.y);
				}
			} else if (contributing) {
				StartOpenPath(leftBound, leftBound.bot);
			}

			if (IsHorizontal(leftBound)) {
				PushHorz(leftBound);
			} else {
				scanlineSet.add(leftBound.top.y);
			}
		} // while (HasLocMinAtY())
	}

	private void PushHorz(Active ae) {
		ae.nextInSEL = sel;
		sel = ae;
	}

	private @Nullable Active PopHorz() {
		Active ae = sel;
		if (ae != null) {
			sel = sel.nextInSEL;
		}
		return ae;
	}

	private OutPt AddLocalMinPoly(Active ae1, Active ae2, Point64 pt) {
		return AddLocalMinPoly(ae1, ae2, pt, false);
	}

	private OutPt AddLocalMinPoly(Active ae1, Active ae2, Point64 pt, boolean isNew) {
		OutRec outrec = NewOutRec();
		ae1.outrec = outrec;
		ae2.outrec = outrec;

		if (IsOpen(ae1)) {
			outrec.owner = null;
			outrec.isOpen = true;
			if (ae1.windDx > 0) {
				SetSides(outrec, ae1, ae2);
			} else {
				SetSides(outrec, ae2, ae1);
			}
		} else {
			outrec.isOpen = false;
			Active prevHotEdge = GetPrevHotEdge(ae1);
			// e.windDx is the winding direction of the **input** paths
			// and unrelated to the winding direction of output polygons.
			// Output orientation is determined by e.outrec.frontE which is
			// the ascending edge (see AddLocalMinPoly).
			if (prevHotEdge != null) {
				if (usingPolytree) {
					SetOwner(outrec, prevHotEdge.outrec);
				}
				if (OutrecIsAscending(prevHotEdge) == isNew) {
					SetSides(outrec, ae2, ae1);
				} else {
					SetSides(outrec, ae1, ae2);
				}
			} else {
				outrec.owner = null;
				if (isNew) {
					SetSides(outrec, ae1, ae2);
				} else {
					SetSides(outrec, ae2, ae1);
				}
			}
		}

		OutPt op = new OutPt(pt, outrec);
		outrec.pts = op;
		return op;
	}

	private OutPt AddLocalMaxPoly(Active ae1, Active ae2, Point64 pt) {
		if (IsJoined(ae1)) {
			Split(ae1, pt);
		}
		if (IsJoined(ae2)) {
			Split(ae2, pt);
		}

		if (IsFront(ae1) == IsFront(ae2)) {
			if (IsOpenEnd(ae1)) {
				SwapFrontBackSides(ae1.outrec);
			} else if (IsOpenEnd(ae2)) {
				SwapFrontBackSides(ae2.outrec);
			} else {
				succeeded = false;
				return null;
			}
		}

		OutPt result = AddOutPt(ae1, pt);
		if (ae1.outrec == ae2.outrec) {
			OutRec outrec = ae1.outrec;
			outrec.pts = result;

			if (usingPolytree) {
				Active e = GetPrevHotEdge(ae1);
				outrec.isSweepRing = true;
				outrec.isSweepOuter = IsFront(ae1);
				if (e == null) {
					outrec.owner = null;
				} else {
					SetOwner(outrec, e.outrec);
					// nb: outRec.owner here is likely NOT the real
					// owner but this will be checked in RecursiveCheckOwners()
				}
			}
			UncoupleOutRec(ae1);
			result = outrec.pts;
			if (outrec.owner != null && outrec.owner.frontEdge == null) {
				outrec.owner = GetRealOutRec(outrec.owner);
			}
		}
		// and to preserve the winding orientation of outrec ...
		else if (IsOpen(ae1)) {
			if (ae1.windDx < 0) {
				JoinOutrecPaths(ae1, ae2);
			} else {
				JoinOutrecPaths(ae2, ae1);
			}
		} else if (ae1.outrec.idx < ae2.outrec.idx) {
			JoinOutrecPaths(ae1, ae2);
		} else {
			JoinOutrecPaths(ae2, ae1);
		}

		return result;
	}

	private static void JoinOutrecPaths(Active ae1, Active ae2) {
		// join ae2 outrec path onto ae1 outrec path and then delete ae2 outrec path
		// pointers. (NB Only very rarely do the joining ends share the same coords.)
		OutPt p1Start = ae1.outrec.pts;
		OutPt p2Start = ae2.outrec.pts;
		OutPt p1End = p1Start.next;
		OutPt p2End = p2Start.next;
		if (IsFront(ae1)) {
			p2End.prev = p1Start;
			p1Start.next = p2End;
			p2Start.next = p1End;
			p1End.prev = p2Start;
			ae1.outrec.pts = p2Start;
			// nb: if IsOpen(e1) then e1 & e2 must be a 'maximaPair'
			ae1.outrec.frontEdge = ae2.outrec.frontEdge;
			if (ae1.outrec.frontEdge != null) {
				ae1.outrec.frontEdge.outrec = ae1.outrec;
			}
		} else {
			p1End.prev = p2Start;
			p2Start.next = p1End;
			p1Start.next = p2End;
			p2End.prev = p1Start;

			ae1.outrec.backEdge = ae2.outrec.backEdge;
			if (ae1.outrec.backEdge != null) {
				ae1.outrec.backEdge.outrec = ae1.outrec;
			}
		}

		// after joining, the ae2.OutRec must contains no vertices ...
		ae2.outrec.frontEdge = null;
		ae2.outrec.backEdge = null;
		ae2.outrec.pts = null;

		if (IsOpenEnd(ae1)) {
			ae2.outrec.pts = ae1.outrec.pts;
			ae1.outrec.pts = null;
		} else {
			SetOwner(ae2.outrec, ae1.outrec);
			ae2.outrec.isJoined = !ae2.outrec.isOpen;
		}

		// and ae1 and ae2 are maxima and are about to be dropped from the Actives list.
		ae1.outrec = null;
		ae2.outrec = null;
	}

	private static OutPt AddOutPt(Active ae, Point64 pt) {

		// Outrec.OutPts: a circular doubly-linked-list of POutPt where ...
		// opFront[.Prev]* ~~~> opBack & opBack == opFront.Next
		OutRec outrec = ae.outrec;
		boolean toFront = IsFront(ae);
		OutPt opFront = outrec.pts;
		OutPt opBack = opFront.next;

		if (toFront && (pt.opEquals(opFront.pt))) {
			return opFront;
		} else if (!toFront && (pt.opEquals(opBack.pt))) {
			return opBack;
		}

		OutPt newOp = new OutPt(pt, outrec);
		opBack.prev = newOp;
		newOp.prev = opFront;
		newOp.next = opBack;
		opFront.next = newOp;
		if (toFront) {
			outrec.pts = newOp;
		}
		return newOp;
	}

	private OutRec NewOutRec() {
		OutRec result = new OutRec();
		result.idx = outrecList.size();
		outrecList.add(result);
		return result;
	}

	private OutPt StartOpenPath(Active ae, Point64 pt) {
		OutRec outrec = NewOutRec();
		outrec.isOpen = true;
		if (ae.windDx > 0) {
			outrec.frontEdge = ae;
			outrec.backEdge = null;
		} else {
			outrec.frontEdge = null;
			outrec.backEdge = ae;
		}

		ae.outrec = outrec;
		OutPt op = new OutPt(pt, outrec);
		outrec.pts = op;
		return op;
	}

	private void UpdateEdgeIntoAEL(Active ae) {
		ae.bot = ae.top;
		ae.vertexTop = NextVertex(ae);
		ae.top = ae.vertexTop.pt;
		ae.curX = ae.bot.x;
		SetDx(ae);

		if (IsJoined(ae)) {
			Split(ae, ae.bot);
		}

		if (IsHorizontal(ae)) {
			if (!IsOpen(ae)) {
				TrimHorz(ae, preserveCollinear);
			}
			return;
		}
		scanlineSet.add(ae.top.y);

		// rounded TopX values can hide a wrong order between edges leaving a shared
		// vertex, so restore their order here rather than crossing them further on
		Active prev = ae.prevInAEL;
		while (prev != null && prev.bot.opEquals(ae.bot) && !IsHorizontal(prev)
				&& InternalClipper.crossProductSign(prev.top, ae.bot, ae.top) > 0) {
			IntersectEdges(prev, ae, ae.bot);
			SwapPositionsInAEL(prev, ae);
			prev = ae.prevInAEL;
		}

		Active next = ae.nextInAEL;
		while (next != null && next.bot.opEquals(ae.bot) && !IsHorizontal(next)
				&& InternalClipper.crossProductSign(next.top, ae.bot, ae.top) < 0) {
			IntersectEdges(ae, next, ae.bot);
			SwapPositionsInAEL(ae, next);
			next = ae.nextInAEL;
		}

		CheckJoinLeft(ae, ae.bot);
		CheckJoinRight(ae, ae.bot, true); // (#500)
	}

	private static Active FindEdgeWithMatchingLocMin(Active e) {
		Active result = e.nextInAEL;
		while (result != null) {
			if (result.localMin.opEquals(e.localMin)) {
				return result;
			}
			if (!IsHorizontal(result) && e.bot.opNotEquals(result.bot)) {
				result = null;
			} else {
				result = result.nextInAEL;
			}
		}
		result = e.prevInAEL;
		while (result != null) {
			if (result.localMin.opEquals(e.localMin)) {
				return result;
			}
			if (!IsHorizontal(result) && e.bot.opNotEquals(result.bot)) {
				return null;
			}
			result = result.prevInAEL;
		}
		return result;
	}

	private void IntersectEdges(Active ae1, Active ae2, Point64 pt) {
		OutPt resultOp = null;

		// MANAGE OPEN PATH INTERSECTIONS SEPARATELY ...
		if (hasOpenPaths && (IsOpen(ae1) || IsOpen(ae2))) {
			if (IsOpen(ae1) && IsOpen(ae2)) {
				return;
			}
			// the following line avoids duplicating quite a bit of code
			if (IsOpen(ae2)) {
				Active temp = ae1;
				ae1 = ae2;
				ae2 = temp;
			}
			if (IsJoined(ae2)) {
				Split(ae2, pt); // needed for safety
			}

			if (cliptype == ClipType.Union) {
				if (!IsHotEdge(ae2)) {
					return;
				}
			} else if (ae2.localMin.polytype == PathType.Subject) {
				return;
			}

			switch (fillrule) {
				case Positive :
					if (ae2.windCount != 1) {
						return;
					}
					break;
				case Negative :
					if (ae2.windCount != -1) {
						return;
					}
					break;
				default :
					if (Math.abs(ae2.windCount) != 1) {
						return;
					}
					break;
			}

			// toggle contribution ...
			if (IsHotEdge(ae1)) {
				resultOp = AddOutPt(ae1, pt);
				if (IsFront(ae1)) {
					ae1.outrec.frontEdge = null;
				} else {
					ae1.outrec.backEdge = null;
				}
				ae1.outrec = null;
			}

			// horizontal edges can pass under open paths at a LocMins
			else if (pt.opEquals(ae1.localMin.vertex.pt) && !IsOpenEnd(ae1.localMin.vertex)) {
				// find the other side of the LocMin and
				// if it's 'hot' join up with it ...
				Active ae3 = FindEdgeWithMatchingLocMin(ae1);
				if (ae3 != null && IsHotEdge(ae3)) {
					ae1.outrec = ae3.outrec;
					if (ae1.windDx > 0) {
						SetSides(ae3.outrec, ae1, ae3);
					} else {
						SetSides(ae3.outrec, ae3, ae1);
					}
					return;
				}

				resultOp = StartOpenPath(ae1, pt);
			} else {
				resultOp = StartOpenPath(ae1, pt);
			}

			return;
		}

		// MANAGING CLOSED PATHS FROM HERE ON
		if (IsJoined(ae1)) {
			Split(ae1, pt);
		}
		if (IsJoined(ae2)) {
			Split(ae2, pt);
		}

		// UPDATE WINDING COUNTS...

		int oldE1WindCount, oldE2WindCount;
		if (ae1.localMin.polytype == ae2.localMin.polytype) {
			if (fillrule == FillRule.EvenOdd) {
				oldE1WindCount = ae1.windCount;
				ae1.windCount = ae2.windCount;
				ae2.windCount = oldE1WindCount;
			} else {
				if (ae1.windCount + ae2.windDx == 0) {
					ae1.windCount = -ae1.windCount;
				} else {
					ae1.windCount += ae2.windDx;
				}
				if (ae2.windCount - ae1.windDx == 0) {
					ae2.windCount = -ae2.windCount;
				} else {
					ae2.windCount -= ae1.windDx;
				}
			}
		} else {
			if (fillrule != FillRule.EvenOdd) {
				ae1.windCount2 += ae2.windDx;
			} else {
				ae1.windCount2 = (ae1.windCount2 == 0 ? 1 : 0);
			}
			if (fillrule != FillRule.EvenOdd) {
				ae2.windCount2 -= ae1.windDx;
			} else {
				ae2.windCount2 = (ae2.windCount2 == 0 ? 1 : 0);
			}
		}

		switch (fillrule) {
			case Positive :
				oldE1WindCount = ae1.windCount;
				oldE2WindCount = ae2.windCount;
				break;
			case Negative :
				oldE1WindCount = -ae1.windCount;
				oldE2WindCount = -ae2.windCount;
				break;
			default :
				oldE1WindCount = Math.abs(ae1.windCount);
				oldE2WindCount = Math.abs(ae2.windCount);
				break;
		}

		boolean e1WindCountIs0or1 = oldE1WindCount == 0 || oldE1WindCount == 1;
		boolean e2WindCountIs0or1 = oldE2WindCount == 0 || oldE2WindCount == 1;

		if ((!IsHotEdge(ae1) && !e1WindCountIs0or1) || (!IsHotEdge(ae2) && !e2WindCountIs0or1)) {
			return;
		}

		// NOW PROCESS THE INTERSECTION ...

		// if both edges are 'hot' ...
		if (IsHotEdge(ae1) && IsHotEdge(ae2)) {
			if ((oldE1WindCount != 0 && oldE1WindCount != 1) || (oldE2WindCount != 0 && oldE2WindCount != 1)
					|| (ae1.localMin.polytype != ae2.localMin.polytype && cliptype != ClipType.Xor)) {
				resultOp = AddLocalMaxPoly(ae1, ae2, pt);
			} else if (IsFront(ae1) || (ae1.outrec == ae2.outrec)) {
				// this 'else if' condition isn't strictly needed but
				// it's sensible to split polygons that only touch at
				// a common vertex (not at common edges).
				resultOp = AddLocalMaxPoly(ae1, ae2, pt);
				AddLocalMinPoly(ae1, ae2, pt);
			} else {
				// can't treat as maxima & minima
				resultOp = AddOutPt(ae1, pt);
				AddOutPt(ae2, pt);
				SwapOutrecs(ae1, ae2);
			}
		}

		// if one or other edge is 'hot' ...
		else if (IsHotEdge(ae1)) {
			resultOp = AddOutPt(ae1, pt);
			SwapOutrecs(ae1, ae2);
		} else if (IsHotEdge(ae2)) {
			resultOp = AddOutPt(ae2, pt);
			SwapOutrecs(ae1, ae2);
		}

		// neither edge is 'hot'
		else {
			long e1Wc2, e2Wc2;
			switch (fillrule) {
				case Positive :
					e1Wc2 = ae1.windCount2;
					e2Wc2 = ae2.windCount2;
					break;
				case Negative :
					e1Wc2 = -ae1.windCount2;
					e2Wc2 = -ae2.windCount2;
					break;
				default :
					e1Wc2 = Math.abs(ae1.windCount2);
					e2Wc2 = Math.abs(ae2.windCount2);
					break;
			}

			if (!IsSamePolyType(ae1, ae2)) {
				resultOp = AddLocalMinPoly(ae1, ae2, pt);
			} else if (oldE1WindCount == 1 && oldE2WindCount == 1) {
				resultOp = null;
				switch (cliptype) {
					case Union :
						if (e1Wc2 > 0 && e2Wc2 > 0) {
							return;
						}
						resultOp = AddLocalMinPoly(ae1, ae2, pt);
						break;

					case Difference :
						if (((GetPolyType(ae1) == PathType.Clip) && (e1Wc2 > 0) && (e2Wc2 > 0))
								|| ((GetPolyType(ae1) == PathType.Subject) && (e1Wc2 <= 0) && (e2Wc2 <= 0))) {
							resultOp = AddLocalMinPoly(ae1, ae2, pt);
						}

						break;

					case Xor :
						resultOp = AddLocalMinPoly(ae1, ae2, pt);
						break;

					default : // ClipType.Intersection:
						if (e1Wc2 <= 0 || e2Wc2 <= 0) {
							return;
						}
						resultOp = AddLocalMinPoly(ae1, ae2, pt);
						break;
				}
			}
		}
	}

	private void DeleteFromAEL(Active ae) {
		Active prev = ae.prevInAEL;
		Active next = ae.nextInAEL;
		if (prev == null && next == null && ae != actives) {
			return; // already deleted
		}
		if (prev != null) {
			prev.nextInAEL = next;
		} else {
			actives = next;
		}
		if (next != null) {
			next.prevInAEL = prev;
		}
		// cleared so that a repeat call still sees the edge as deleted
		ae.prevInAEL = null;
		ae.nextInAEL = null;
	}

	/**
	 * ae, at AEL position i, is left of maxX, the largest curX before it. Grows or
	 * starts the window that ends at ae so that it holds every earlier edge further
	 * right, merging the windows it reaches.
	 */
	private void AddToSelWindow(Active ae, int i, long maxX) {
		final long x = ae.curX;
		int lo = i;
		Active first = ae;

		for (;;) {
			SelWindow last = selWindows.isEmpty() ? null : selWindows.get(selWindows.size() - 1);
			final int base = last == null ? 0 : last.hi;

			while (lo > base && first.prevInAEL.curX > x) {
				first = first.prevInAEL;
				--lo;
			}
			if (lo > base || last == null || last.maxX <= x) {
				break;
			}

			lo = last.lo;
			first = last.first;
			selWindows.remove(selWindows.size() - 1);
		}

		selWindows.add(new SelWindow(lo, i + 1, maxX, first));
	}

	/**
	 * Returns true when the edges are still sorted by curX (i.e. no intersections).
	 */
	private boolean AdjustCurrXAndFindSelWindows(long topY) {
		selWindows.clear();
		topEdges = null;
		Active topTail = null;
		long maxX = Long.MIN_VALUE;
		int i = 0;

		for (Active ae = actives; ae != null; ae = ae.nextInAEL, i++) {
			// it is safe to ignore 'joined' edges here because
			// if necessary they will be split in IntersectEdges()
			ae.curX = TopX(ae, topY);
			if (ae.top.y == topY) {
				if (topTail == null) {
					topEdges = ae;
				} else {
					topTail.nextAtTop = ae;
				}
				ae.nextAtTop = null;
				topTail = ae;
			}

			if (ae.curX < maxX) {
				AddToSelWindow(ae, i, maxX);
			} else {
				maxX = ae.curX;
			}
		}

		return selWindows.isEmpty();
	}

	/**
	 * Executes the core clipping algorithm for a solution that doesn't need nesting.
	 *
	 * @param ct the clipping operation to perform
	 * @param fillRule the fill rule used during clipping
	 * @see #ExecuteInternal(ClipType, FillRule, boolean)
	 */
	protected final void ExecuteInternal(ClipType ct, FillRule fillRule) {
		ExecuteInternal(ct, fillRule, false);
	}

	/**
	 * Executes the core clipping algorithm for the currently loaded input paths.
	 * Subclasses call this before converting the generated solution into the desired
	 * output format.
	 *
	 * @param ct the clipping operation to perform
	 * @param fillRule the fill rule used during clipping
	 * @param usePolytree whether the solution's nesting will be needed
	 * @return {@code true} when clipping succeeded
	 */
	protected final boolean ExecuteInternal(ClipType ct, FillRule fillRule, boolean usePolytree) {
		fillrule = fillRule;
		cliptype = ct;
		usingPolytree = usePolytree;
		Reset();
		if (ct == ClipType.NoClip || !HasScanline()) {
			return true;
		}
		long y = PopScanline();
		while (succeeded) {
			InsertLocalMinimaIntoAEL(y);
			Active ae;
			while ((ae = PopHorz()) != null) {
				DoHorizontal(ae);
			}
			if (!horzSegList.isEmpty()) {
				ConvertHorzSegsToJoins();
				horzSegList.clear();
			}
			currentBotY = y; // bottom of scanbeam
			if (!HasScanline()) {
				break;
			}
			y = PopScanline(); // y new top of scanbeam
			DoIntersections(y);
			DoTopOfScanbeam(y);
			while ((ae = PopHorz()) != null) {
				DoHorizontal(ae);
			}
		}

		if (succeeded) {
			ProcessHorzJoins();
		}
		return succeeded;
	}

	private void DoIntersections(long topY) {
		curXAtTop = false;
		if (BuildIntersectList(topY)) {
			ProcessIntersectList();
			DisposeIntersectNodes();
		}
	}

	private void DisposeIntersectNodes() {
		intersectList.clear();
	}

	private void AddNewIntersectNode(Active ae1, Active ae2, long topY) {
		Point64 ip = new Point64();
		if (!InternalClipper.getLineIntersectPt(ae1.bot, ae1.top, ae2.bot, ae2.top, ip)) {
			ip = new Point64(ae1.curX, topY);
		}

		if (ip.y > currentBotY || ip.y < topY) {
			double absDx1 = Math.abs(ae1.dx);
			double absDx2 = Math.abs(ae2.dx);
			if (absDx1 > 100 || absDx2 > 100) {
				// move onto the flatter edge, using only its part inside the scanbeam since
				// near parallel edges can meet far beyond it
				final Active ae = (absDx1 > absDx2) ? ae1 : ae2;
				ip = InternalClipper.getClosestPtOnSegment(ip, new Point64(TopX(ae, currentBotY), currentBotY), new Point64(TopX(ae, topY), topY));
				// the projection is rounded in double, which can overshoot with huge
				// coordinates
				ip.y = Math.max(topY, Math.min(currentBotY, ip.y));
			} else {
				if (ip.y < topY) {
					ip.y = topY;
				} else {
					ip.y = currentBotY;
				}
				if (absDx1 < absDx2) {
					ip.x = TopX(ae1, ip.y);
				} else {
					ip.x = TopX(ae2, ip.y);
				}
			}
		}
		IntersectNode node = new IntersectNode(ip, ae1, ae2);
		intersectList.add(node);
	}

	/**
	 * Merges the sorted ranges [lo, mid) and [mid, hi) of selOrder in place. An edge
	 * taken from the right range intersects every edge it passes, nearest first.
	 */
	private void MergeSelRange(int lo, int mid, int hi, long topY) {
		final Active[] order = selOrder;
		if (order[mid - 1].curX <= order[mid].curX) {
			return;
		}

		while (lo < mid && mid < hi) {
			final Active right = order[mid];
			if (right.curX < order[lo].curX) {
				for (int i = mid; i > lo; --i) {
					AddNewIntersectNode(order[i - 1], right, topY);
					order[i] = order[i - 1];
				}
				order[lo] = right;
				++mid;
			}
			++lo;
		}
	}

	private boolean BuildIntersectList(long topY) {
		if (actives == null || actives.nextInAEL == null) {
			return false;
		}

		// Calculate edge positions at the top of the current scanbeam, and from this
		// we will determine the intersections required to reach these new positions.
		// If the edges are still in order there are no intersections, so the sort can be
		// skipped.
		if (AdjustCurrXAndFindSelWindows(topY)) {
			curXAtTop = true;
			return false;
		}

		// A stable bottom-up merge sort by curX finds the intersections, and only edges
		// inside a window ever move. Merge blocks stay aligned to the AEL head and
		// windows are visited left to right, which keeps the full sort's node order for
		// intersections at the same point. selOrder is indexed by AEL position, though
		// only the window slots are used.
		final int maxHi = selWindows.get(selWindows.size() - 1).hi;
		if (selOrder.length < maxHi) {
			selOrder = new Active[Math.max(maxHi, selOrder.length * 2)];
		}
		for (SelWindow w : selWindows) {
			Active ae = w.first;
			for (int k = w.lo; k < w.hi; ++k, ae = ae.nextInAEL) {
				selOrder[k] = ae;
			}
		}

		for (int half = 1; !selWindows.isEmpty(); half <<= 1) {
			final int block = half << 1;
			int kept = 0;

			for (int k = 0; k < selWindows.size(); ++k) {
				final SelWindow w = selWindows.get(k);
				int mid = w.lo / block * block + half;
				if (mid <= w.lo) {
					mid += block;
				}
				for (; mid < w.hi; mid += block) {
					MergeSelRange(Math.max(w.lo, mid - half), mid, Math.min(w.hi, mid + half), topY);
				}
				if (w.lo / block != (w.hi - 1) / block) {
					selWindows.set(kept++, w);
				}
			}

			selWindows.subList(kept, selWindows.size()).clear();
		}

		return !intersectList.isEmpty();
	}

	private void ProcessIntersectList() {
		// We now have a list of intersections required so that edges will be
		// correctly positioned at the top of the scanbeam. However, it's important
		// that edge intersections are processed from the bottom up, but it's also
		// crucial that intersections only occur between adjacent edges.

		// First we sort so intersections proceed in a bottom up order. The sort must be
		// stable because the order of intersections at the same point changes the output
		intersectList.sort((a, b) -> {
			if (a.pt.y == b.pt.y) {
				if (a.pt.x == b.pt.x) {
					return 0;
				}
				return (a.pt.x < b.pt.x) ? -1 : 1;
			}
			return (a.pt.y > b.pt.y) ? -1 : 1;
		});

		// Now as we process these intersections, we must sometimes adjust the order
		// to ensure that intersecting edges are always adjacent ...
		for (int i = 0; i < intersectList.size(); ++i) {
			if (!EdgesAdjacentInAEL(intersectList.get(i))) {
				int j = i + 1;
				while (!EdgesAdjacentInAEL(intersectList.get(j))) {
					j++;
				}
				// swap
				Collections.swap(intersectList, i, j);
			}

			IntersectNode node = intersectList.get(i);
			IntersectEdges(node.edge1, node.edge2, node.pt);
			SwapPositionsInAEL(node.edge1, node.edge2);

			node.edge1.curX = node.pt.x;
			node.edge2.curX = node.pt.x;
			CheckJoinLeft(node.edge2, node.pt, true);
			CheckJoinRight(node.edge1, node.pt, true);
		}
	}

	private void SwapPositionsInAEL(Active ae1, Active ae2) {
		// preconditon: ae1 must be immediately to the left of ae2
		Active next = ae2.nextInAEL;
		if (next != null) {
			next.prevInAEL = ae1;
		}
		Active prev = ae1.prevInAEL;
		if (prev != null) {
			prev.nextInAEL = ae2;
		}
		ae2.prevInAEL = prev;
		ae2.nextInAEL = ae1;
		ae1.prevInAEL = ae2;
		ae1.nextInAEL = next;
		if (ae2.prevInAEL == null) {
			actives = ae2;
		}
	}

	private static final class HorzDirection {
		final boolean leftToRight;
		final long leftX;
		final long rightX;

		HorzDirection(boolean leftToRight, long leftX, long rightX) {
			this.leftToRight = leftToRight;
			this.leftX = leftX;
			this.rightX = rightX;
		}
	}

	private static HorzDirection ResetHorzDirection(Active horz, @Nullable Vertex vertexMax) {
		if (horz.bot.x == horz.top.x) {
			// the horizontal edge is going nowhere ...
			long leftX = horz.curX;
			long rightX = horz.curX;
			Active ae = horz.nextInAEL;
			while (ae != null && ae.vertexTop != vertexMax) {
				ae = ae.nextInAEL;
			}
			return new HorzDirection(ae != null, leftX, rightX);
		}

		if (horz.curX < horz.top.x) {
			return new HorzDirection(true, horz.curX, horz.top.x);
		}
		return new HorzDirection(false, horz.top.x, horz.curX); // right to left
	}

	private void TrimHorz(Active horzEdge, boolean preserveCollinear) {
		boolean wasTrimmed = false;
		Point64 pt = NextVertex(horzEdge).pt;

		while (pt.y == horzEdge.top.y) {
			// always trim 180 deg. spikes (in closed paths)
			// but otherwise break if preserveCollinear = true
			if (preserveCollinear && (pt.x < horzEdge.top.x) != (horzEdge.bot.x < horzEdge.top.x)) {
				break;
			}

			horzEdge.vertexTop = NextVertex(horzEdge);
			horzEdge.top = pt;
			wasTrimmed = true;
			if (IsMaxima(horzEdge)) {
				break;
			}
			pt = NextVertex(horzEdge).pt;
		}
		if (wasTrimmed) {
			SetDx(horzEdge); // +/-infinity
		}
	}

	private void AddToHorzSegList(OutPt op) {
		if (op.outrec.isOpen) {
			return;
		}
		horzSegList.add(new HorzSegment(op));
	}

	private OutPt GetLastOp(Active hotEdge) {
		OutRec outrec = hotEdge.outrec;
		return (hotEdge == outrec.frontEdge) ? outrec.pts : outrec.pts.next;
	}

	private void DoHorizontal(Active horz)
	/*-
	 * Notes: Horizontal edges (HEs) at scanline intersections (i.e. at the top or  *
	 * bottom of a scanbeam) are processed as if layered.The order in which HEs     *
	 * are processed doesn't matter. HEs intersect with the bottom vertices of      *
	 * other HEs[#] and with non-horizontal edges [*]. Once these intersections     *
	 * are completed, intermediate HEs are 'promoted' to the next edge in their     *
	 * bounds, and they in turn may be intersected[%] by other HEs.                 *
	 *                                                                              *
	 * eg: 3 horizontals at a scanline:    /   |                     /           /  *
	 *              |                     /    |     (HE3)o ========%========== o   *
	 *              o ======= o(HE2)     /     |         /         /                *
	 *          o ============#=========*======*========#=========o (HE1)           *
	 *         /              |        /       |       /                            *
	 *******************************************************************************/
	{
		Point64 pt;
		boolean horzIsOpen = IsOpen(horz);
		long Y = horz.bot.y;

		@Nullable
		Vertex vertexMax = horzIsOpen ? GetCurrYMaximaVertex_Open(horz) : GetCurrYMaximaVertex(horz);

		HorzDirection direction = ResetHorzDirection(horz, vertexMax);
		boolean isLeftToRight = direction.leftToRight;
		long rightX = direction.rightX;
		long leftX = direction.leftX;

		if (IsHotEdge(horz)) {
			OutPt op = AddOutPt(horz, new Point64(horz.curX, Y));
			AddToHorzSegList(op);
		}

		for (;;) {
			// loops through consec. horizontal edges (if open)
			@Nullable
			Active ae = isLeftToRight ? horz.nextInAEL : horz.prevInAEL;

			while (ae != null) {
				if (ae.vertexTop == vertexMax) {
					// do this first!!
					if (IsHotEdge(horz) && IsJoined(ae)) {
						Split(ae, ae.top);
					}

					if (IsHotEdge(horz)) {
						while (horz.vertexTop != vertexMax) {
							AddOutPt(horz, horz.top);
							UpdateEdgeIntoAEL(horz);
						}
						if (isLeftToRight) {
							AddLocalMaxPoly(horz, ae, horz.top);
						} else {
							AddLocalMaxPoly(ae, horz, horz.top);
						}
					}
					DeleteFromAEL(ae);
					DeleteFromAEL(horz);
					return;
				}

				// if horzEdge is a maxima, keep going until we reach
				// its maxima pair, otherwise check for break conditions
				if (vertexMax != horz.vertexTop || IsOpenEnd(horz)) {
					// otherwise stop when 'ae' is beyond the end of the horizontal line
					if ((isLeftToRight && ae.curX > rightX) || (!isLeftToRight && ae.curX < leftX)) {
						break;
					}

					if (ae.curX == horz.top.x && !IsHorizontal(ae)) {
						pt = NextVertex(horz).pt;

						// to maximize the possibility of putting open edges into
						// solutions, we'll only break if it's past HorzEdge's end
						if (IsOpen(ae) && !IsSamePolyType(ae, horz) && !IsHotEdge(ae)) {
							if ((isLeftToRight && (TopX(ae, pt.y) > pt.x)) || (!isLeftToRight && (TopX(ae, pt.y) < pt.x))) {
								break;
							}
						}
						// otherwise for edges at horzEdge's end, only stop when horzEdge's
						// outslope is greater than e's slope when heading right or when
						// horzEdge's outslope is less than e's slope when heading left.
						else if ((isLeftToRight && (TopX(ae, pt.y) >= pt.x)) || (!isLeftToRight && (TopX(ae, pt.y) <= pt.x))) {
							break;
						}
					}
				}

				pt = new Point64(ae.curX, Y);

				if (isLeftToRight) {
					IntersectEdges(horz, ae, pt);
					SwapPositionsInAEL(horz, ae);
					CheckJoinLeft(ae, pt);
					horz.curX = ae.curX;
					ae = horz.nextInAEL;
				} else {
					IntersectEdges(ae, horz, pt);
					SwapPositionsInAEL(ae, horz);
					CheckJoinRight(ae, pt);
					horz.curX = ae.curX;
					ae = horz.prevInAEL;
				}

				if (IsHotEdge(horz)) {
					// nb: The outrec containing the op returned by IntersectEdges
					// above may no longer be associated with horzEdge.
					AddToHorzSegList(GetLastOp(horz));
				}

			} // we've reached the end of this horizontal

			// check if we've finished looping
			// through consecutive horizontals
			if (horzIsOpen && IsOpenEnd(horz)) {
				// ie open at top
				if (IsHotEdge(horz)) {
					AddOutPt(horz, horz.top);
					if (IsFront(horz)) {
						horz.outrec.frontEdge = null;
					} else {
						horz.outrec.backEdge = null;
					}
					horz.outrec = null;
				}
				DeleteFromAEL(horz);
				return;
			}

			if (NextVertex(horz).pt.y != horz.top.y) {
				break;
			}

			// still more horizontals in bound to process ...
			if (IsHotEdge(horz)) {
				AddOutPt(horz, horz.top);
			}

			UpdateEdgeIntoAEL(horz);

			direction = ResetHorzDirection(horz, vertexMax);
			isLeftToRight = direction.leftToRight;
			rightX = direction.rightX;
			leftX = direction.leftX;

		} // end for loop and end of (possible consecutive) horizontals

		if (IsHotEdge(horz)) {
			OutPt op = AddOutPt(horz, horz.top);
			AddToHorzSegList(op);
		}
		UpdateEdgeIntoAEL(horz); // this is the end of an intermediate horiz.
	}

	private void DoIntermediateVertex(Active ae) {
		if (IsHotEdge(ae)) {
			AddOutPt(ae, ae.top);
		}
		UpdateEdgeIntoAEL(ae);
		if (IsHorizontal(ae)) {
			PushHorz(ae); // horizontals are processed later
		}
	}

	private void DoTopOfScanbeam(long y) {
		if (curXAtTop) {
			// On a sorted beam every curX is already at y and only the edges ending at y
			// change. Nothing below reorders the edges still to be visited, so visiting
			// them in their AEL order matches the walk further down.
			for (Active e = topEdges; e != null; e = e.nextAtTop) {
				// a maxima partner deleted by an earlier DoMaxima
				if (e.prevInAEL == null && e.nextInAEL == null && e != actives) {
					continue;
				}
				if (IsMaxima(e)) {
					DoMaxima(e);
				} else {
					DoIntermediateVertex(e);
				}
			}
			return;
		}

		Active ae = actives;
		while (ae != null) {
			// NB 'ae' will never be horizontal here
			if (ae.top.y == y) {
				ae.curX = ae.top.x;
				if (IsMaxima(ae)) {
					ae = DoMaxima(ae); // TOP OF BOUND (MAXIMA)
					continue;
				}

				DoIntermediateVertex(ae);
			} else { // i.e. not the top of the edge
				ae.curX = TopX(ae, y);
			}

			ae = ae.nextInAEL;
		}
	}

	private Active DoMaxima(Active ae) {
		Active prevE = null;
		Active nextE, maxPair = null;
		prevE = ae.prevInAEL;
		nextE = ae.nextInAEL;

		if (IsOpenEnd(ae)) {
			if (IsHotEdge(ae)) {
				AddOutPt(ae, ae.top);
			}
			if (!IsHorizontal(ae)) {
				if (IsHotEdge(ae)) {
					if (IsFront(ae)) {
						ae.outrec.frontEdge = null;
					} else {
						ae.outrec.backEdge = null;
					}
					ae.outrec = null;
				}
				DeleteFromAEL(ae);
			}
			return nextE;
		}

		maxPair = GetMaximaPair(ae);
		if (maxPair == null) {
			return nextE; // eMaxPair is horizontal
		}

		if (IsJoined(ae)) {
			Split(ae, ae.top);
		}
		if (IsJoined(maxPair)) {
			Split(maxPair, maxPair.top);
		}

		// only non-horizontal maxima here.
		// process any edges between maxima pair ...
		while (!nextE.equals(maxPair)) {
			IntersectEdges(ae, nextE, ae.top);
			SwapPositionsInAEL(ae, nextE);
			nextE = ae.nextInAEL;
		}

		if (IsOpen(ae)) {
			if (IsHotEdge(ae)) {
				AddLocalMaxPoly(ae, maxPair, ae.top);
			}
			DeleteFromAEL(maxPair);
			DeleteFromAEL(ae);
			return (prevE != null ? prevE.nextInAEL : actives);
		}

		// here ae.nextInAel == ENext == EMaxPair ...
		if (IsHotEdge(ae)) {
			AddLocalMaxPoly(ae, maxPair, ae.top);
		}

		DeleteFromAEL(ae);
		DeleteFromAEL(maxPair);
		return (prevE != null ? prevE.nextInAEL : actives);
	}

	private static boolean IsJoined(Active e) {
		return e.joinWith != JoinWith.None;
	}

	private void Split(Active e, Point64 currPt) {
		if (e.joinWith == JoinWith.Right) {
			e.joinWith = JoinWith.None;
			e.nextInAEL.joinWith = JoinWith.None;
			AddLocalMinPoly(e, e.nextInAEL, currPt, true);
		} else {
			e.joinWith = JoinWith.None;
			e.prevInAEL.joinWith = JoinWith.None;
			AddLocalMinPoly(e.prevInAEL, e, currPt, true);
		}
	}

	private void CheckJoinLeft(Active e, Point64 pt) {
		CheckJoinLeft(e, pt, false);
	}

	private void CheckJoinLeft(Active e, Point64 pt, boolean checkCurrX) {
		@Nullable
		Active prev = e.prevInAEL;
		if (prev == null || !IsHotEdge(e) || !IsHotEdge(prev) || IsHorizontal(e) || IsHorizontal(prev) || IsOpen(e) || IsOpen(prev)) {
			return;
		}

		// Trivial join check (#490)
		if ((pt.y < e.top.y + 2 || pt.y < prev.top.y + 2) && ((e.bot.y > pt.y) || (prev.bot.y > pt.y))) {
			return;
		}

		// Position and Collinearity checks
		if (checkCurrX) {
			if (Clipper.perpendicDistFromLineSqrd(pt, prev.bot, prev.top) > 0.25) {
				return;
			}
		} else if (e.curX != prev.curX) {
			return;
		}
		if (!InternalClipper.isCollinear(e.top, pt, prev.top)) {
			return;
		}

		// when the region between the edges is filled, it ends at pt, and linking their
		// ends without pt would cut it off
		if (e.outrec != prev.outrec && IsFront(prev)) {
			AddOutPt(e, pt);
		}

		// Join/Split logic
		if (e.outrec.idx == prev.outrec.idx) {
			AddLocalMaxPoly(prev, e, pt);
		} else if (e.outrec.idx < prev.outrec.idx) {
			JoinOutrecPaths(e, prev);
		} else {
			JoinOutrecPaths(prev, e);
		}
		prev.joinWith = JoinWith.Right;
		e.joinWith = JoinWith.Left;
	}

	private void CheckJoinRight(Active e, Point64 pt) {
		CheckJoinRight(e, pt, false);
	}

	private void CheckJoinRight(Active e, Point64 pt, boolean checkCurrX) {
		@Nullable
		Active next = e.nextInAEL;
		if (next == null || !IsHotEdge(e) || !IsHotEdge(next) || IsHorizontal(e) || IsHorizontal(next) || IsOpen(e) || IsOpen(next)) {
			return;
		}

		// Trivial join check (#490)
		if ((pt.y < e.top.y + 2 || pt.y < next.top.y + 2) && ((e.bot.y > pt.y) || (next.bot.y > pt.y))) {
			return;
		}

		// Position and Collinearity checks
		if (checkCurrX) {
			if (Clipper.perpendicDistFromLineSqrd(pt, next.bot, next.top) > 0.35) {
				return;
			}
		} else if (e.curX != next.curX) {
			return;
		}
		if (!InternalClipper.isCollinear(e.top, pt, next.top)) {
			return;
		}

		// when the region between the edges is filled, it ends at pt, and linking their
		// ends without pt would cut it off
		if (e.outrec != next.outrec && IsFront(e)) {
			AddOutPt(e, pt);
		}

		// Join/Split logic
		if (e.outrec.idx == next.outrec.idx) {
			AddLocalMaxPoly(e, next, pt);
		} else if (e.outrec.idx < next.outrec.idx) {
			JoinOutrecPaths(e, next);
		} else {
			JoinOutrecPaths(next, e);
		}
		e.joinWith = JoinWith.Right;
		next.joinWith = JoinWith.Left;
	}

	private static void FixOutRecPts(OutRec outrec) {
		OutPt op = outrec.pts;
		do {
			op.outrec = outrec;
			op = op.next;
		} while (op != outrec.pts);
	}

	private static boolean SetHorzSegHeadingForward(HorzSegment hs, OutPt opP, OutPt opN) {
		if (opP.pt.x == opN.pt.x) {
			return false;
		}
		if (opP.pt.x < opN.pt.x) {
			hs.leftOp = opP;
			hs.rightOp = opN;
			hs.leftToRight = true;
		} else {
			hs.leftOp = opN;
			hs.rightOp = opP;
			hs.leftToRight = false;
		}
		return true;
	}

	private static boolean UpdateHorzSegment(HorzSegment hs) {
		OutPt op = hs.leftOp;
		OutRec outrec = GetRealOutRec(op.outrec);
		boolean outrecHasEdges = outrec.frontEdge != null;
		long currY = op.pt.y;
		OutPt opP = op, opN = op;
		if (outrecHasEdges) {
			OutPt opA = outrec.pts, opZ = opA.next;
			while (opP != opZ && opP.prev.pt.y == currY) {
				opP = opP.prev;
			}
			while (opN != opA && opN.next.pt.y == currY) {
				opN = opN.next;
			}
		} else {
			while (opP.prev != opN && opP.prev.pt.y == currY) {
				opP = opP.prev;
			}
			while (opN.next != opP && opN.next.pt.y == currY) {
				opN = opN.next;
			}
		}
		boolean result = SetHorzSegHeadingForward(hs, opP, opN) && hs.leftOp.horz == null;

		if (result) {
			hs.leftOp.horz = hs;
			// a run that backtracks can extend left of leftOp
			hs.minX = opP.pt.x;
			for (OutPt o = opP; o != opN; o = o.next) {
				hs.minX = Math.min(hs.minX, o.next.pt.x);
			}
		} else {
			hs.rightOp = null; // (for sorting)
		}
		return result;
	}

	private static OutPt DuplicateOp(OutPt op, boolean insertAfter) {
		OutPt result = new OutPt(op.pt, op.outrec);
		if (insertAfter) {
			result.next = op.next;
			result.next.prev = result;
			result.prev = op;
			op.next = result;
		} else {
			result.prev = op.prev;
			result.prev.next = result;
			result.next = op;
			op.prev = result;
		}
		return result;
	}

	private int HorzSegSort(@Nullable HorzSegment hs1, @Nullable HorzSegment hs2) {
		if (hs1 == null || hs2 == null) {
			return 0;
		}
		if (hs1.rightOp == null) {
			return hs2.rightOp == null ? 0 : 1;
		} else if (hs2.rightOp == null) {
			return -1;
		} else {
			return Long.compare(hs1.leftOp.pt.x, hs2.leftOp.pt.x);
		}
	}

	private void ConvertHorzSegsToJoins() {
		int k = 0;
		for (HorzSegment hs : horzSegList) {
			if (UpdateHorzSegment(hs)) {
				k++;
			}
		}
		if (k < 2) {
			return;
		}
		horzSegList.sort(this::HorzSegSort);
		// joining moves leftOp, so the sort order alone can't end the search below
		for (int i = k - 2; i >= 0; i--) {
			HorzSegment hs = horzSegList.get(i);
			hs.minX = Math.min(hs.minX, horzSegList.get(i + 1).minX);
		}

		for (int i = 0; i < k - 1; i++) {
			HorzSegment hs1 = horzSegList.get(i);
			// for each HorzSegment, find others that overlap
			for (int j = i + 1; j < k; j++) {
				HorzSegment hs2 = horzSegList.get(j);
				if (hs2.minX >= hs1.rightOp.pt.x) {
					break; // no later segment can overlap hs1
				}
				if ((hs2.leftOp.pt.x >= hs1.rightOp.pt.x) || (hs2.leftToRight == hs1.leftToRight) || (hs2.rightOp.pt.x <= hs1.leftOp.pt.x)) {
					continue;
				}
				long currY = hs1.leftOp.pt.y;
				if ((hs1).leftToRight) {
					while (hs1.leftOp.next.pt.y == currY && hs1.leftOp.next.pt.x <= hs2.leftOp.pt.x) {
						hs1.leftOp = hs1.leftOp.next;
					}
					while (hs2.leftOp.prev.pt.y == currY && hs2.leftOp.prev.pt.x <= hs1.leftOp.pt.x) {
						(hs2).leftOp = (hs2).leftOp.prev;
					}
					HorzJoin join = new HorzJoin(DuplicateOp((hs1).leftOp, true), DuplicateOp((hs2).leftOp, false));
					horzJoinList.add(join);
				} else {
					while (hs1.leftOp.prev.pt.y == currY && hs1.leftOp.prev.pt.x <= hs2.leftOp.pt.x) {
						hs1.leftOp = hs1.leftOp.prev;
					}
					while (hs2.leftOp.next.pt.y == currY && hs2.leftOp.next.pt.x <= (hs1).leftOp.pt.x) {
						hs2.leftOp = (hs2).leftOp.next;
					}
					HorzJoin join = new HorzJoin(DuplicateOp((hs2).leftOp, true), DuplicateOp((hs1).leftOp, false));
					horzJoinList.add(join);
				}
			}
		}
	}

	private static Path64 GetCleanPath(OutPt op) {
		Path64 result = new Path64();
		OutPt op2 = op;
		while (op2.next != op && ((op2.pt.x == op2.next.pt.x && op2.pt.x == op2.prev.pt.x) || (op2.pt.y == op2.next.pt.y && op2.pt.y == op2.prev.pt.y))) {
			op2 = op2.next;
		}
		result.add(op2.pt);
		OutPt prevOp = op2;
		op2 = op2.next;
		while (op2 != op) {
			if ((op2.pt.x != op2.next.pt.x || op2.pt.x != prevOp.pt.x) && (op2.pt.y != op2.next.pt.y || op2.pt.y != prevOp.pt.y)) {
				result.add(op2.pt);
				prevOp = op2;
			}
			op2 = op2.next;
		}
		return result;
	}

	private static PointInPolygonResult PointInOpPolygon(Point64 pt, OutPt op) {
		if (op == op.next || op.prev == op.next) {
			return PointInPolygonResult.IsOutside;
		}
		OutPt op2 = op;
		do {
			if (op.pt.y != pt.y) {
				break;
			}
			op = op.next;
		} while (op != op2);
		if (op.pt.y == pt.y) { // not a proper polygon
			return PointInPolygonResult.IsOutside;
		}

		// must be above or below to get here
		boolean isAbove = op.pt.y < pt.y, startingAbove = isAbove;
		int val = 0;

		op2 = op.next;
		while (op2 != op) {
			if (isAbove) {
				while (op2 != op && op2.pt.y < pt.y) {
					op2 = op2.next;
				}
			} else {
				while (op2 != op && op2.pt.y > pt.y) {
					op2 = op2.next;
				}
			}
			if (op2 == op) {
				break;
			}

			// must have touched or crossed the pt.y horizontal
			// and this must happen an even number of times

			if (op2.pt.y == pt.y) // touching the horizontal
			{
				if (op2.pt.x == pt.x || (op2.pt.y == op2.prev.pt.y && (pt.x < op2.prev.pt.x) != (pt.x < op2.pt.x))) {
					return PointInPolygonResult.IsOn;
				}
				op2 = op2.next;
				if (op2 == op) {
					break;
				}
				continue;
			}

			if (op2.pt.x <= pt.x || op2.prev.pt.x <= pt.x) {
				if ((op2.prev.pt.x < pt.x && op2.pt.x < pt.x)) {
					val = 1 - val; // toggle val
				} else {
					int d = InternalClipper.crossProductSign(op2.prev.pt, op2.pt, pt);
					if (d == 0) {
						return PointInPolygonResult.IsOn;
					}
					if ((d < 0) == isAbove) {
						val = 1 - val;
					}
				}
			}
			isAbove = !isAbove;
			op2 = op2.next;
		}

		if (isAbove != startingAbove) {
			int d = InternalClipper.crossProductSign(op2.prev.pt, op2.pt, pt);
			if (d == 0) {
				return PointInPolygonResult.IsOn;
			}
			if ((d < 0) == isAbove) {
				val = 1 - val;
			}
		}

		if (val == 0) {
			return PointInPolygonResult.IsOutside;
		} else {
			return PointInPolygonResult.IsInside;
		}
	}

	private static boolean Path1InsidePath2(OutPt op1, OutPt op2) {
		// we need to make some accommodation for rounding errors
		// so we won't jump if the first vertex is found outside
		PointInPolygonResult pip = PointInPolygonResult.IsOn;
		OutPt op = op1;
		do {
			switch (PointInOpPolygon(op.pt, op2)) {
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
			op = op.next;
		} while (op != op1);
		// result is unclear, so try again using cleaned paths
		return InternalClipper.path2ContainsPath1(GetCleanPath(op1), GetCleanPath(op2)); // #973
	}

	/**
	 * Path1InsidePath2 variant using a StripeIndex cached on the owner. Small owners
	 * and the ambiguity fallback defer to the brute-force overload, so results
	 * match.
	 */
	private static boolean Path1InsidePath2(OutPt op1, OutRec owner, int indexThreshold) {
		if (owner.path.size() <= indexThreshold) {
			return Path1InsidePath2(op1, owner.pts);
		}
		if (owner.pipIndex == null) {
			owner.pipIndex = StripeIndex.fromRing(owner.pts);
		}
		// empty means the index declined this ring (see StripeIndex.build)
		if (owner.pipIndex.isEmpty()) {
			return Path1InsidePath2(op1, owner.pts);
		}

		PointInPolygonResult pip = PointInPolygonResult.IsOn;
		OutPt op = op1;
		do {
			PointInPolygonResult opPip = owner.pipIndex.pointInPolygon(op.pt);
			if (opPip != PointInPolygonResult.IsOn) {
				if (pip == opPip) {
					return pip == PointInPolygonResult.IsInside;
				}
				pip = opPip;
			}
			op = op.next;
		} while (op != op1);
		// ambiguous, defer to the exact cleaned-path test
		return InternalClipper.path2ContainsPath1(GetCleanPath(op1), GetCleanPath(owner.pts)); // #973
	}

	private void MoveSplits(OutRec fromOr, OutRec toOr) {
		if (fromOr.splits == null) {
			return;
		}
		if (toOr.splits == null) {
			toOr.splits = new ArrayList<>();
		}
		for (int i : fromOr.splits) {
			if (i != toOr.idx) {
				toOr.splits.add(i);
			}
		}

		fromOr.splits.clear();
	}

	private void ProcessHorzJoins() {
		for (HorzJoin j : horzJoinList) {
			OutRec or1 = GetRealOutRec(j.op1.outrec);
			OutRec or2 = GetRealOutRec(j.op2.outrec);

			OutPt op1b = j.op1.next;
			OutPt op2b = j.op2.prev;
			j.op1.next = j.op2;
			j.op2.prev = j.op1;
			op1b.prev = op2b;
			op2b.next = op1b;

			if (or1 == or2) { // 'join' is really a split
				or1.isSweepRing = false;
				or2 = NewOutRec();
				or2.pts = op1b;
				FixOutRecPts(or2);

				// if or1->pts has moved to or2 then update or1->pts
				if (or1.pts.outrec == or2) {
					or1.pts = j.op1;
					or1.pts.outrec = or1;
				}

				if (usingPolytree) { // #498, #520, #584, D#576, #618
					if (Path1InsidePath2(or1.pts, or2.pts)) {
						// swap or1's & or2's pts
						OutPt temp = or2.pts;
						or2.pts = or1.pts;
						or1.pts = temp;
						FixOutRecPts(or1);
						FixOutRecPts(or2);
						// or2 is now inside or1
						or2.owner = or1;
					} else if (Path1InsidePath2(or2.pts, or1.pts)) {
						or2.owner = or1;
					} else {
						or2.owner = or1.owner;
					}

					if (or1.splits == null) {
						or1.splits = new ArrayList<>();
					}
					or1.splits.add(or2.idx);
				} else {
					or2.owner = or1;
				}
			} else { // joining, not splitting
				if (!or2.isSweepRing || or1.isSweepOuter != or2.isSweepOuter) {
					or1.isSweepRing = false;
				}
				// the sweep's side tests against or2 say nothing about or1, so a chain through
				// or2 must stop
				or2.isSweepRing = false;
				or2.pts = null;
				if (usingPolytree) {
					SetOwner(or2, or1);
					MoveSplits(or2, or1); // #618
				} else {
					or2.owner = or1;
				}
			}
		}
	}

	private static boolean PtsReallyClose(Point64 pt1, Point64 pt2) {
		return (Math.abs(pt1.x - pt2.x) < 2) && (Math.abs(pt1.y - pt2.y) < 2);
	}

	private static boolean IsVerySmallTriangle(OutPt op) {
		return op.next.next == op.prev && (PtsReallyClose(op.prev.pt, op.next.pt) || PtsReallyClose(op.pt, op.next.pt) || PtsReallyClose(op.pt, op.prev.pt));
	}

	private static boolean IsValidClosedPath(@Nullable OutPt op) {
		return op != null && op.next != op && op.next != op.prev && !IsVerySmallTriangle(op);
	}

	private static OutPt DisposeOutPt(OutPt op) {
		op.prev.next = op.next;
		op.next.prev = op.prev;
		return op.next;
	}

	private static void DisposeOutPts(OutRec outrec) {
		outrec.pts = null;
		outrec.isDisposed = true;
	}

	private void CleanCollinear(OutRec outrec) {
		outrec = GetRealOutRec(outrec);

		if (outrec == null || outrec.isOpen) {
			return;
		}

		// rings split off while cleaning are triangles, which cleaning leaves as they
		// are, so by a twist's turn every ring but the pending twists has its final
		// winding
		final boolean judged = outrec.isPending;

		if (outrec.pts.next == outrec.pts || outrec.pts.next == outrec.pts.prev || (outrec.isPending && !IsTwistARegion(outrec, null))) {
			DisposeOutPts(outrec);
			return;
		}
		outrec.isPending = false;

		OutPt startOp = outrec.pts;
		OutPt op2 = startOp;
		for (;;) {
			// NB if preserveCollinear == true, then only remove 180 deg. spikes
			if ((InternalClipper.isCollinear(op2.prev.pt, op2.pt, op2.next.pt)) && ((op2.pt.opEquals(op2.prev.pt)) || (op2.pt.opEquals(op2.next.pt))
					|| !getPreserveCollinear() || (InternalClipper.dotProduct(op2.prev.pt, op2.pt, op2.next.pt) < 0))) {
				if (op2 == outrec.pts) {
					outrec.pts = op2.prev;
				}
				op2 = DisposeOutPt(op2);
				if (op2.next == op2 || op2.next == op2.prev) {
					DisposeOutPts(outrec);
					return;
				}
				startOp = op2;
				continue;
			}
			op2 = op2.next;
			if (op2 == startOp) {
				break;
			}
		}
		FixSelfIntersects(outrec);

		// a very small triangle, whether cleaning or splitting left it, stays only where
		// the input shows it's a region. It waits at the end of the list for a twist
		// around it to be judged, and then lies inside it if it stays.
		if (judged || outrec.pts == null || !IsVerySmallTriangle(outrec.pts)) {
			return;
		}

		final OutRec[] twist = new OutRec[1];
		if (IsTwistARegion(outrec, twist)) {
			return;
		}
		if (twist[0] == null) {
			DisposeOutPts(outrec);
			return;
		}

		OutRec later = NewOutRec();
		later.owner = twist[0];
		later.isPending = true;
		later.pts = outrec.pts;
		DisposeOutPts(outrec);
		FixOutRecPts(later);
	}

	private static boolean IsFilledWinding(int wind, FillRule fillrule) {
		switch (fillrule) {
			case EvenOdd :
				return IsOdd(wind);
			case NonZero :
				return wind != 0;
			case Positive :
				return wind > 0;
			default :
				return wind < 0;
		}
	}

	/**
	 * Rounding a neck narrower than a unit can twist it into an X, leaving a
	 * triangular loop beyond it with the opposite sign. The loop is a real region
	 * when, at a point q inside it and inside the rest of the ring, the input's
	 * answer is the one the loop claims, and no point of the loop farther than
	 * {@link TwistLoop#NEAR_DIST} from the input can differ from q.
	 * <p>
	 * The answer changes only across input edges and the ring's winding only across
	 * its own edges, so each such edge entering the loop may leave beyond it, as
	 * seen from q, only a piece within NEAR_DIST of one input edge. No other ring
	 * may enter the loop. A path or ring wholly inside the loop and beyond NEAR_DIST
	 * of its sides is left out, its winding at q too, since the loop claims only the
	 * region around it. A PolyTree may already have nested such a ring under the
	 * rest of the ring instead of under the loop, so there it still counts.
	 *
	 * @param twist    the loop (or lone small triangle) to judge
	 * @param waitsFor when not null, its element receives a twist not yet judged
	 *                 that surrounds this loop (and the result is false)
	 */
	private boolean IsTwistARegion(OutRec twist, @Nullable OutRec[] waitsFor) {
		final OutRec outrec = twist.isTwist ? twist.owner : null;
		final TwistLoop loop = new TwistLoop(twist.pts.pt, twist.pts.next.pt, twist.pts.next.next.pt);

		
		// a small triangle is a region only when it has room for a point NEAR_DIST from
		// each of its sides
		if (!loop.isMeasurable() || (IsVerySmallTriangle(twist.pts) && !loop.hasRoomInside()) || !loop.init()) {
			return false;
		}

		// input edges close to the loop, as consecutive pairs of points
		final List<Point64> nearEdges = new ArrayList<>();
		int subjWind = 0, clipWind = 0;

		for (LocalMinima lm : minimaList) {
			if (lm.isOpen) {
				continue;
			}
			int wind = 0;
			Vertex v = lm.vertex;

			// each closed path's edges run from one local minimum to the next
			do {
				final Point64 u0 = v.pt;
				final Point64 u1 = v.next.pt;

				if (!loop.isDeep(u0) || !loop.isDeep(u1)) {
					final int w = loop.edgeWinding(u0, u1);
					if (w == TwistLoop.INVALID) {
						return false;
					}
					wind += w;

					if (loop.isBoundsNear(u0, u1)) {
						final boolean local = loop.isLocal(u0) && loop.isLocal(u1);
						if (loop.isEnteredBy(u0, u1) && (!local || !loop.isCutNear(u0, u1, u0, u1))) {
							return false;
						}
						if (local) {
							nearEdges.add(u0);
							nearEdges.add(u1);
						}
					}
				}
				v = v.next;
			} while ((v.flags & VertexFlags.LocalMin) == VertexFlags.None);

			if (lm.polytype == PathType.Clip) {
				clipWind += wind;
			} else {
				subjWind += wind;
			}
		}

		int restWind = 0, otherWind = 0;
		boolean isWaiting = false;

		for (OutRec ring : outrecList) {
			if (ring == twist || ring.isOpen || !IsValidClosedPath(ring.pts)) {
				continue;
			}
			int ringWind = 0;
			OutPt op = ring.pts;

			do {
				final Point64 u = op.pt;
				final Point64 v = op.next.pt;

				if (ring == outrec || usingPolytree || !loop.isDeep(u) || !loop.isDeep(v)) {
					final int w = loop.edgeWinding(u, v);
					if (w == TwistLoop.INVALID) {
						return false;
					}
					ringWind += w;

					if (loop.isEnteredBy(u, v)
							&& (ring != outrec || !loop.isLocal(u) || !loop.isLocal(v) || !loop.isCutNearAny(u, v, nearEdges))) {
						return false;
					}
				}
				op = op.next;
			} while (op != ring.pts);

			if (ring == outrec) {
				restWind = ringWind;
			} else if (!ring.isPending) {
				otherWind += ringWind;
			} else if (ringWind != 0) {
				// a twist not yet judged may still go, so a small triangle waits for it
				if (waitsFor == null) {
					return false;
				}
				waitsFor[0] = ring;
				isWaiting = true;
			}
		}

		if (isWaiting) {
			return false;
		}

		// Inside an outer ring the loop claims a hole with nothing else there, and
		// inside a hole ring an island. In a PolyTree the loop becomes a child of the
		// ring, so the ring must be at the depth its winding claims.
		final int loopWind = loop.getWinding();
		if (outrec == null) {
			// a lone small triangle claims an island where nothing else is filled, or a hole
			// in one outer ring
			if (loopWind == 0 || otherWind != (loopWind > 0 ? 0 : 1)) {
				return false;
			}
			restWind = -loopWind;
		} else if (loopWind == 0 || restWind != -loopWind || otherWind != (restWind > 0 ? 0 : 1)
				|| (usingPolytree && (outrec.polypath == null || outrec.polypath.getIsHole() != (restWind < 0)))) {
			return false;
		}

		final boolean subj = IsFilledWinding(subjWind, fillrule), clip = IsFilledWinding(clipWind, fillrule);
		switch (cliptype) {
			case Intersection :
				return (subj && clip) == (restWind < 0);
			case Union :
				return (subj || clip) == (restWind < 0);
			case Difference :
				return (subj && !clip) == (restWind < 0);
			case Xor :
				return (subj != clip) == (restWind < 0);
			default :
				return false;
		}
	}

	private void DoSplitOp(OutRec outrec, OutPt splitOp) {
		// splitOp.prev <=> splitOp &&
		// splitOp.next <=> splitOp.next.next are intersecting
		OutPt prevOp = splitOp.prev;
		OutPt nextNextOp = splitOp.next.next;
		outrec.pts = prevOp;
//		OutPt result = prevOp;

		Point64 ip = new Point64();
		InternalClipper.getLineIntersectPt(prevOp.pt, splitOp.pt, splitOp.next.pt, nextNextOp.pt, ip);

		double area1 = area(prevOp);
		double absArea1 = Math.abs(area1);

		if (absArea1 < 2) {
			DisposeOutPts(outrec);
			return;
		}

		double area2 = AreaTriangle(ip, splitOp.pt, splitOp.next.pt);
		double absArea2 = Math.abs(area2);
		outrec.isSweepRing = false;

		// de-link splitOp and splitOp.next from the path
		// while inserting the intersection point
		if (ip.opEquals(prevOp.pt) || ip.opEquals(nextNextOp.pt)) {
			nextNextOp.prev = prevOp;
			prevOp.next = nextNextOp;
		} else {
			OutPt newOp2 = new OutPt(ip, outrec);
			newOp2.prev = prevOp;
			newOp2.next = nextNextOp;
			nextNextOp.prev = newOp2;
			prevOp.next = newOp2;
		}

		if (absArea2 < 1) {
			return;
		}

		// nb: area1 is the path's area *before* splitting, whereas area2 is
		// the area of the triangle containing splitOp & splitOp.next.
		// So the only way for these areas to have the same sign is if
		// the split triangle is larger than the path containing prevOp or
		// if there's more than one self-intersection.
		// A smaller loop of the opposite sign is a twist. It becomes a candidate hole
		// (or island) of the ring, which CleanCollinear discards unless the input shows
		// it is a real region.
		final boolean isTwist = absArea2 <= absArea1 && (area2 > 0) != (area1 > 0);

		OutRec newOutRec = NewOutRec();
		newOutRec.owner = isTwist ? outrec : outrec.owner;
		newOutRec.isTwist = isTwist;
		newOutRec.isPending = isTwist;
		splitOp.outrec = newOutRec;
		splitOp.next.outrec = newOutRec;

		OutPt newOp = new OutPt(ip, newOutRec);
		newOp.prev = splitOp.next;
		newOp.next = splitOp;
		newOutRec.pts = newOp;
		splitOp.prev = newOp;
		splitOp.next.next = newOp;

		if (!usingPolytree || isTwist) {
			return;
		}

		if (Path1InsidePath2(prevOp, newOp)) {
			if (newOutRec.splits == null) {
				newOutRec.splits = new ArrayList<>();
			}
			newOutRec.splits.add(outrec.idx);
		} else {
			if (outrec.splits == null) {
				outrec.splits = new ArrayList<>();
			}
			outrec.splits.add(newOutRec.idx);
		}
	}

	private void FixSelfIntersects(OutRec outrec) {
		OutPt op2 = outrec.pts;
		// triangles can't self-intersect
		if (op2.prev == op2.next.next) {
			return;
		}
		for (;;) {
			if (InternalClipper.segsIntersect(op2.prev.pt, op2.pt, op2.next.pt, op2.next.next.pt)) {
				if (op2 == outrec.pts || op2.next == outrec.pts) {
					outrec.pts = outrec.pts.prev;
				}
				DoSplitOp(outrec, op2);
				if (outrec.pts == null) {
					return;
				}
				op2 = outrec.pts;
				// triangles can't self-intersect
				if (op2.prev == op2.next.next) {
					break;
				}
				continue;
			}
			op2 = op2.next;
			if (op2 == outrec.pts) {
				break;
			}
		}
	}

	/**
	 * Converts a linked {@link OutPt} solution into a {@link Path64}.
	 *
	 * @param op the linked solution points to convert
	 * @param reverse whether to traverse the points in reverse order
	 * @param isOpen whether the source path is open
	 * @param path receives the converted path
	 * @return {@code true} when a non-degenerate path was produced
	 */
	public static boolean buildPath(@Nullable OutPt op, boolean reverse, boolean isOpen, Path64 path) {
		if (op == null || op.next == op || (!isOpen && op.next == op.prev)) {
			return false;
		}
		path.clear();

		Point64 lastPt;
		OutPt op2;
		if (reverse) {
			lastPt = op.pt;
			op2 = op.prev;
		} else {
			op = op.next;
			lastPt = op.pt;
			op2 = op.next;
		}
		// points are mutable, so solutions get copies rather than the engine's own
		path.add(new Point64(lastPt));

		while (op2 != op) {
			if (op2.pt.opNotEquals(lastPt)) {
				lastPt = op2.pt;
				path.add(new Point64(lastPt));
			}
			if (reverse) {
				op2 = op2.prev;
			} else {
				op2 = op2.next;
			}
		}

		return true;
	}

	/**
	 * Builds closed and open path solutions from the current clipping result.
	 *
	 * @param solutionClosed receives closed solution paths
	 * @param solutionOpen receives open solution paths
	 * @return always {@code true}
	 */
	protected final boolean BuildPaths(Paths64 solutionClosed, Paths64 solutionOpen) {
		solutionClosed.clear();
		solutionOpen.clear();
		solutionClosed.ensureCapacity(outrecList.size());
		if (hasOpenPaths) {
			solutionOpen.ensureCapacity(outrecList.size());
		}

		int i = 0;
		// outrecList.Count is not static here because
		// CleanCollinear can indirectly add additional OutRec
		while (i < outrecList.size()) {
			OutRec outrec = outrecList.get(i++);
			if (outrec.pts == null) {
				continue;
			}

			Path64 path = new Path64();
			if (outrec.isOpen) {
				if (buildPath(outrec.pts, getReverseSolution(), true, path)) {
					solutionOpen.add(path);
				}
			} else {
				CleanCollinear(outrec);
				// closed paths should always return a Positive orientation
				// except when reverseSolution == true
				if (buildPath(outrec.pts, getReverseSolution(), false, path)) {
					solutionClosed.add(path);
				}
			}
		}
		return true;
	}

	private boolean CheckBounds(OutRec outrec) {
		if (outrec.pts == null) {
			return false;
		}
		if (outrec.bounds != null && !outrec.bounds.isEmpty()) {
			return true;
		}
		CleanCollinear(outrec);
		if (outrec.pts == null) {
			return false;
		}
		Path64 path = new Path64();
		if (!buildPath(outrec.pts, getReverseSolution(), false, path)) {
			return false;
		}
		outrec.path = path;
		outrec.bounds = InternalClipper.getBounds(path);
		return true;
	}

	private boolean CheckSplitOwner(OutRec outrec, List<Integer> splits, @Nullable OutRec skipOwner) {
		// nb: use indexing (not an iterator) in case 'splits' is modified inside this
		// loop (#1029)
		for (int i = 0; i < splits.size(); i++) {
			OutRec split = outrecList.get(splits.get(i));
			if (split.pts == null && split.splits != null) {
				if (split.recursiveSplit == outrec) {
					continue;
				}
				split.recursiveSplit = outrec; // emptied OutRecs can reference each other
				if (CheckSplitOwner(outrec, split.splits, skipOwner)) {
					return true; // #942
				}
			}

			final boolean disposed = split.isDisposed;
			split = GetRealOutRec(split);
			// a disposed split leads on to its source's owner, which is no piece of the
			// source
			if (split == null || split == outrec || (disposed && split == skipOwner) || split.recursiveSplit == outrec) {
				continue;
			}
			split.recursiveSplit = outrec; // prevent infinite loops (#599)

			if (split.splits != null && CheckSplitOwner(outrec, split.splits, skipOwner)) {
				return true;
			}
			if (!CheckBounds(split) || !split.bounds.contains(outrec.bounds) || !Path1InsidePath2(outrec.pts, split, pipIndexThreshold)) {
				continue;
			}
			if (!IsValidOwner(outrec, split)) {
				// split is owned by outrec (#957)
				split.owner = outrec.owner;
				split.isSweepRing = false;
			}
			outrec.owner = split; // found in split
			return true;
		}
		return false;
	}

	/**
	 * Returns whether any vertex of op1 is on the given side of op2 even when moved
	 * a little, since a vertex near the boundary can change sides after rounding.
	 */
	private static boolean HasVertexClearlyOn(OutPt op1, OutPt op2, PointInPolygonResult side) {
		final int k = 2;
		OutPt op = op1;
		do {
			final Point64 p = op.pt;
			if (PointInOpPolygon(p, op2) == side && PointInOpPolygon(new Point64(p.x - k, p.y - k), op2) == side
					&& PointInOpPolygon(new Point64(p.x + k, p.y - k), op2) == side
					&& PointInOpPolygon(new Point64(p.x - k, p.y + k), op2) == side
					&& PointInOpPolygon(new Point64(p.x + k, p.y + k), op2) == side) {
				return true;
			}
			op = op.next;
		} while (op != op1);
		return false;
	}

	private void BuildSweepBands() {
		final long limit = 1L << 44;
		final List<SweepBand> bands = new ArrayList<>(minimaList.size());

		for (LocalMinima lm : minimaList) {
			Vertex v = lm.vertex;
			SweepBand band = new SweepBand(v.pt.y);
			do {
				band.top = Math.min(band.top, v.pt.y);
				band.bottom = Math.max(band.bottom, v.pt.y);
				band.isSmall = band.isSmall && Math.abs(v.pt.x) <= limit && Math.abs(v.pt.y) <= limit;
				v = v.next;
			} while ((v.flags & VertexFlags.LocalMin) == VertexFlags.None);
			// the edge into the next minimum spans up to it
			band.bottom = Math.max(band.bottom, v.pt.y);
			bands.add(band);
		}

		bands.sort((a, b) -> Long.compare(a.top, b.top));
		SweepBand last = null;
		for (SweepBand band : bands) {
			if (last != null && band.top <= last.bottom) {
				last.bottom = Math.max(last.bottom, band.bottom);
				last.isSmall = last.isSmall && band.isSmall;
			} else {
				sweepBands.add(band);
				last = band;
			}
		}
	}

	/**
	 * Beyond 2^44 the sweep's rounding has nested rings where they don't lie. Only
	 * edges in the ring's band can share a scanline with it, so input elsewhere
	 * can't change where the sweep closes it.
	 */
	private boolean IsInputSmall(OutRec outrec) {
		if (sweepBands.isEmpty()) {
			BuildSweepBands();
		}
		// find the last band starting at or above the ring's top
		int lo = 0, hi = sweepBands.size();
		while (lo < hi) {
			final int mid = (lo + hi) >>> 1;
			if (sweepBands.get(mid).top <= outrec.bounds.top) {
				lo = mid + 1;
			} else {
				hi = mid;
			}
		}
		return lo > 0 && sweepBands.get(lo - 1).isSmall;
	}

	/**
	 * An unplaced sibling keeps its sweep owner, and one placed as the sweep has it
	 * holds the parent the sweep gives it, so a sibling of the ring's sweep type
	 * adds no nesting level, and nor does a ring joined into its owner.
	 */
	private static boolean IsSweepSibling(OutRec owner, OutRec outrec) {
		return (owner.isSweepRing && owner.isSweepOuter == outrec.isSweepOuter && (owner.polypath == null || owner.nestsAsSweep)) || owner.isJoined;
	}

	/**
	 * At a ring's close the region right of the previous hot edge is the ring's
	 * exterior, which settles containment exactly where vertex tests can't, as when
	 * the rings overlap by under a unit (PolyClipping/Clipper2#15).
	 */
	private void CheckSweepOwner(OutRec outrec, OutRec sweepOwner, PolyPathBase polypath) {
		if (!sweepOwner.isSweepRing) {
			return;
		}

		// an owner the sweep left unowned goes to the root unchanged, so it nests as the
		// sweep has it before it's placed
		final boolean atRoot = sweepOwner.polypath == null && sweepOwner.owner == null && CheckBounds(sweepOwner);
		if (!atRoot && (sweepOwner.polypath == null || !sweepOwner.nestsAsSweep)) {
			return;
		}

		final boolean inside = sweepOwner.isSweepOuter != outrec.isSweepOuter;
		final OutRec expected = inside ? sweepOwner : sweepOwner.owner;

		if (outrec.owner != expected) {
			if ((!inside && outrec.owner != sweepOwner) || !IsInputSmall(outrec) || HasVertexClearlyOn(outrec.pts, sweepOwner.pts,
					inside ? PointInPolygonResult.IsOutside : PointInPolygonResult.IsInside)) {
				return;
			}
			outrec.owner = expected;
			if (expected != null && expected.polypath == null) {
				RecursiveCheckOwners(expected, polypath);
			}
		}

		outrec.nestsAsSweep = true;
	}

	private void RecursiveCheckOwners(OutRec outrec, PolyPathBase polypath) {
		// pre-condition: outrec will have valid bounds
		// post-condition: if a valid path, outrec will have a polypath

		if (outrec.polypath != null || outrec.bounds == null || outrec.bounds.isEmpty()) {
			return;
		}

		OutRec sweepOwner = outrec.isSweepRing ? outrec.owner : null;
		while (sweepOwner != null && sweepOwner.isJoined) {
			sweepOwner = sweepOwner.owner;
		}

		boolean sweepChain = outrec.isSweepRing;
		OutRec chainEnd = null;
		// a disposed split leads past its source to the source's owner, which the search
		// then skips. Once the ring lies in an owner's bounds but not inside it, they
		// may overlap by under a unit, and from there a disposed split counts as before
		boolean skipDisposed = true;

		// a twist's owner was checked when it was kept, and its corners on the owner's
		// boundary leave containment ambiguous
		while (outrec.owner != null && !outrec.isTwist) {
			if (outrec.owner.splits != null
					&& CheckSplitOwner(outrec, outrec.owner.splits, skipDisposed ? GetRealOutRec(outrec.owner.owner) : null)) {
				break;
			}
			if (outrec.owner.pts != null && CheckBounds(outrec.owner) && outrec.owner.bounds.contains(outrec.bounds)) {
				if (Path1InsidePath2(outrec.pts, outrec.owner, pipIndexThreshold)) {
					chainEnd = outrec.owner;
					break;
				}
				skipDisposed = false;
			}
			sweepChain = sweepChain && IsSweepSibling(outrec.owner, outrec);
			outrec.owner = outrec.owner.owner;
		}

		if (outrec.owner != null && outrec.owner.polypath == null) {
			RecursiveCheckOwners(outrec.owner, polypath);
		}

		// the chain ends at the root or inside a ring of the other type, as the sweep has
		// it if that ring nests so
		outrec.nestsAsSweep = sweepChain && (outrec.owner == null || (outrec.owner == chainEnd && chainEnd.isSweepRing
				&& chainEnd.isSweepOuter != outrec.isSweepOuter && chainEnd.nestsAsSweep));

		// past same-type siblings, the ring the climb accepts is the one the sweep puts
		// the ring beside
		if (sweepChain && chainEnd != null && chainEnd.isSweepRing && chainEnd.isSweepOuter == outrec.isSweepOuter) {
			sweepOwner = chainEnd;
		}

		if (sweepOwner != null) {
			CheckSweepOwner(outrec, sweepOwner, polypath);
		}

		if (outrec.owner != null) {
			outrec.polypath = outrec.owner.polypath.addChild(outrec.path);
		} else {
			outrec.polypath = polypath.addChild(outrec.path);
		}
	}

	/**
	 * Builds a polygon tree, preserving parent-child nesting information, and
	 * collects any open solution paths.
	 *
	 * @param polytree receives the closed solution hierarchy
	 * @param solutionOpen receives open solution paths
	 */
	protected void BuildTree(PolyPathBase polytree, Paths64 solutionOpen) {
		polytree.clear();
		solutionOpen.clear();
		if (hasOpenPaths) {
			solutionOpen.ensureCapacity(outrecList.size());
		}

		int i = 0;
		// outrecList.Count is not static here because
		// CheckBounds below can indirectly add additional
		// OutRec (via FixOutRecPts & CleanCollinear)
		while (i < outrecList.size()) {
			OutRec outrec = outrecList.get(i++);
			if (outrec.pts == null) {
				continue;
			}

			if (outrec.isOpen) {
				Path64 openPath = new Path64();
				if (buildPath(outrec.pts, getReverseSolution(), true, openPath)) {
					solutionOpen.add(openPath);
				}
				continue;
			}
			if (CheckBounds(outrec)) {
				RecursiveCheckOwners(outrec, polytree);
			}
		}
	}

	/**
	 * Returns the bounding rectangle of all currently loaded input paths.
	 *
	 * @return the bounds of the loaded paths, or an empty rectangle when no paths
	 *         have been added
	 */
	public final Rect64 getBounds() {
		Rect64 bounds = Clipper.InvalidRect64.clone();
		// nb: vertexList holds every vertex, including some that aren't linked into a
		// ring
		for (Vertex v : vertexList) {
			bounds.left = Math.min(bounds.left, v.pt.x);
			bounds.right = Math.max(bounds.right, v.pt.x);
			bounds.top = Math.min(bounds.top, v.pt.y);
			bounds.bottom = Math.max(bounds.bottom, v.pt.y);
		}
		// nb: not isEmpty(), since flat paths have bounds too
		return bounds.isValid() ? bounds : new Rect64();
	}

}
