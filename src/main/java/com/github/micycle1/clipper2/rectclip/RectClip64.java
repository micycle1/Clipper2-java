package com.github.micycle1.clipper2.rectclip;

import java.util.ArrayList;
import java.util.List;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.Rect64;
import com.github.micycle1.clipper2.engine.PointInPolygonResult;

/**
 * RectClip64 intersects subject polygons with the specified rectangular
 * clipping region. Polygons may be simple or complex (self-intersecting).
 * <p>
 * This function is extremely fast when compared to the Library's general
 * purpose Intersect clipper. Where Intersect has roughly O(n³) performance,
 * RectClip64 has O(n) performance.
 *
 * @since 1.0.6
 */
public class RectClip64 {

	// NOTE based on RectClip from Clipper2 v1.5.2

	protected enum Location {
		left, top, right, bottom, inside
	}

	protected static final class LocationResult {
		final boolean outside;
		final Location location;

		LocationResult(boolean outside, Location location) {
			this.outside = outside;
			this.location = location;
		}
	}

	protected static final class IntersectionResult {
		final boolean intersects;
		final Location location;

		IntersectionResult(boolean intersects, Location location) {
			this.intersects = intersects;
			this.location = location;
		}
	}

	protected static final class NextLocationResult {
		final Location location;
		final int index;

		NextLocationResult(Location location, int index) {
			this.location = location;
			this.index = index;
		}
	}

	protected final Rect64 rect_;
	protected final Point64 mp_;
	protected final Path64 rectPath_;
	protected Rect64 pathBounds_;
	protected List<OutPt2> results_;
	protected List<OutPt2>[] edges_;
	protected int currIdx_;

	public RectClip64(Rect64 rect) {
		currIdx_ = -1;
		rect_ = rect;
		mp_ = rect.midPoint();
		rectPath_ = rect.asPath();
		results_ = new ArrayList<>();
		edges_ = new ArrayList[8];
		for (int i = 0; i < 8; i++) {
			edges_[i] = new ArrayList<>();
		}
	}

	protected OutPt2 add(Point64 pt) {
		return add(pt, false);
	}

	protected OutPt2 add(Point64 pt, boolean startingNewPath) {
		int curr = results_.size();
		OutPt2 result;
		if (curr == 0 || startingNewPath) {
			result = new OutPt2(pt);
			results_.add(result);
			result.ownerIdx = curr;
			result.prev = result;
			result.next = result;
		} else {
			curr--;
			OutPt2 prevOp = results_.get(curr);
			if (prevOp.pt.equals(pt)) {
				return prevOp;
			}
			result = new OutPt2(pt);
			result.ownerIdx = curr;
			result.next = prevOp.next;
			prevOp.next.prev = result;
			prevOp.next = result;
			result.prev = prevOp;
			results_.set(curr, result);
		}
		return result;
	}

	private static boolean path1ContainsPath2(Path64 p1, Path64 p2) {
		int io = 0;
		for (Point64 pt : p2) {
			PointInPolygonResult pip = InternalClipper.pointInPolygon(pt, p1);
			switch (pip) {
				case IsInside :
					io--;
					break;
				case IsOutside :
					io++;
					break;
			}
			if (Math.abs(io) > 1) {
				break;
			}
		}
		return io <= 0;
	}

	private static boolean isClockwise(Location prev, Location curr, Point64 p1, Point64 p2, Point64 mid) {
		if (areOpposites(prev, curr)) {
			return InternalClipper.crossProductSign(p1, mid, p2) < 0;
		}
		return headingClockwise(prev, curr);
	}

	private static boolean areOpposites(Location a, Location b) {
		return Math.abs(a.ordinal() - b.ordinal()) == 2;
	}

	private static boolean headingClockwise(Location a, Location b) {
		return (a.ordinal() + 1) % 4 == b.ordinal();
	}

	private static Location getAdjacentLocation(Location loc, boolean cw) {
		int d = cw ? 1 : 3;
		return Location.values()[(loc.ordinal() + d) % 4];
	}

	private static OutPt2 unlinkOp(OutPt2 op) {
		if (op.next == op) {
			return null;
		}
		op.prev.next = op.next;
		op.next.prev = op.prev;
		return op.next;
	}

	private static OutPt2 unlinkOpBack(OutPt2 op) {
		if (op.next == op) {
			return null;
		}
		op.prev.next = op.next;
		op.next.prev = op.prev;
		return op.prev;
	}

	private static int getEdgesForPt(Point64 pt, Rect64 r) {
		int res = 0;
		if (pt.x == r.left) {
			res = 1;
		} else if (pt.x == r.right) {
			res = 4;
		}
		if (pt.y == r.top) {
			res += 2;
		} else if (pt.y == r.bottom) {
			res += 8;
		}
		return res;
	}

	private static boolean isHeadingClockwise(Point64 p1, Point64 p2, int idx) {
		switch (idx) {
			case 0 :
				return p2.y < p1.y;
			case 1 :
				return p2.x > p1.x;
			case 2 :
				return p2.y > p1.y;
			default :
				return p2.x < p1.x;
		}
	}

	private static boolean hasHorzOverlap(Point64 l1, Point64 r1, Point64 l2, Point64 r2) {
		return l1.x < r2.x && r1.x > l2.x;
	}

	private static boolean hasVertOverlap(Point64 t1, Point64 b1, Point64 t2, Point64 b2) {
		return t1.y < b2.y && b1.y > t2.y;
	}

	private static void addToEdge(List<OutPt2> edge, OutPt2 op) {
		if (op.edge != null) {
			return;
		}
		op.edge = edge;
		edge.add(op);
	}

	private static void uncoupleEdge(OutPt2 op) {
		if (op.edge == null) {
			return;
		}
		List<OutPt2> e = op.edge;
		for (int i = 0; i < e.size(); i++) {
			if (e.get(i) == op) {
				e.set(i, null);
				break;
			}
		}
		op.edge = null;
	}

	private static void setNewOwner(OutPt2 op, int idx) {
		op.ownerIdx = idx;
		OutPt2 o = op.next;
		while (o != op) {
			o.ownerIdx = idx;
			o = o.next;
		}
	}

	private void addCorner(Location prev, Location curr) {
		add(headingClockwise(prev, curr) ? rectPath_.get(prev.ordinal()) : rectPath_.get(curr.ordinal()));
	}

	private Location addCorner(Location loc, boolean cw) {
		if (cw) {
			add(rectPath_.get(loc.ordinal()));
			return getAdjacentLocation(loc, true);
		} else {
			Location nextLoc = getAdjacentLocation(loc, false);
			add(rectPath_.get(nextLoc.ordinal()));
			return nextLoc;
		}
	}

	protected static LocationResult getLocation(Rect64 r, Point64 pt) {
		Location loc;
		if (pt.x == r.left && pt.y >= r.top && pt.y <= r.bottom) {
			return new LocationResult(false, Location.left);
		}
		if (pt.x == r.right && pt.y >= r.top && pt.y <= r.bottom) {
			return new LocationResult(false, Location.right);
		}
		if (pt.y == r.top && pt.x >= r.left && pt.x <= r.right) {
			return new LocationResult(false, Location.top);
		}
		if (pt.y == r.bottom && pt.x >= r.left && pt.x <= r.right) {
			return new LocationResult(false, Location.bottom);
		}
		if (pt.x < r.left) {
			loc = Location.left;
		} else if (pt.x > r.right) {
			loc = Location.right;
		} else if (pt.y < r.top) {
			loc = Location.top;
		} else if (pt.y > r.bottom) {
			loc = Location.bottom;
		} else {
			loc = Location.inside;
		}
		return new LocationResult(true, loc);
	}

	private static boolean isHorizontal(Point64 a, Point64 b) {
		return a.y == b.y;
	}

	private static boolean getSegmentIntersection(Point64 p1, Point64 p2, Point64 p3, Point64 p4, Point64 ipRefObject) {
		int r1 = InternalClipper.crossProductSign(p1, p3, p4);
		int r2 = InternalClipper.crossProductSign(p2, p3, p4);
		if (r1 == 0) {
			ipRefObject.set(p1);
			if (r2 == 0) {
				return false;
			}
			if (p1.equals(p3) || p1.equals(p4)) {
				return true;
			}
			if (isHorizontal(p3, p4)) {
				return (p1.x > p3.x) == (p1.x < p4.x);
			}
			return (p1.y > p3.y) == (p1.y < p4.y);
		}
		if (r2 == 0) {
			ipRefObject.set(p2);
			if (p2.equals(p3) || p2.equals(p4)) {
				return true;
			}
			if (isHorizontal(p3, p4)) {
				return (p2.x > p3.x) == (p2.x < p4.x);
			}
			return (p2.y > p3.y) == (p2.y < p4.y);
		}
		if ((r1 > 0) == (r2 > 0)) {
			ipRefObject.set(new Point64(0, 0));
			return false;
		}
		int r3 = InternalClipper.crossProductSign(p3, p1, p2);
		int r4 = InternalClipper.crossProductSign(p4, p1, p2);
		if (r3 == 0) {
			ipRefObject.set(p3);
			if (p3.equals(p1) || p3.equals(p2)) {
				return true;
			}
			if (isHorizontal(p1, p2)) {
				return (p3.x > p1.x) == (p3.x < p2.x);
			}
			return (p3.y > p1.y) == (p3.y < p2.y);
		}
		if (r4 == 0) {
			ipRefObject.set(p4);
			if (p4.equals(p1) || p4.equals(p2)) {
				return true;
			}
			if (isHorizontal(p1, p2)) {
				return (p4.x > p1.x) == (p4.x < p2.x);
			}
			return (p4.y > p1.y) == (p4.y < p2.y);
		}
		if ((r3 > 0) == (r4 > 0)) {
			ipRefObject.set(new Point64(0, 0));
			return false;
		}
		return InternalClipper.getLineIntersectPt(p1, p2, p3, p4, ipRefObject);
	}

	protected static IntersectionResult getIntersection(Path64 rectPath, Point64 p, Point64 p2, Location loc, Point64 ipRefObject) {
		ipRefObject.set(new Point64(0, 0));
		switch (loc) {
			case left :
				if (getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(true, loc);
				}
				if (p.y < rectPath.get(0).y && getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(1), ipRefObject)) {
					return new IntersectionResult(true, Location.top);
				}
				if (!getSegmentIntersection(p, p2, rectPath.get(2), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(false, loc);
				}
				return new IntersectionResult(true, Location.bottom);
			case right :
				if (getSegmentIntersection(p, p2, rectPath.get(1), rectPath.get(2), ipRefObject)) {
					return new IntersectionResult(true, loc);
				}
				if (p.y < rectPath.get(0).y && getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(1), ipRefObject)) {
					return new IntersectionResult(true, Location.top);
				}
				if (!getSegmentIntersection(p, p2, rectPath.get(2), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(false, loc);
				}
				return new IntersectionResult(true, Location.bottom);
			case top :
				if (getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(1), ipRefObject)) {
					return new IntersectionResult(true, loc);
				}
				if (p.x < rectPath.get(0).x && getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(true, Location.left);
				}
				if (p.x <= rectPath.get(1).x || !getSegmentIntersection(p, p2, rectPath.get(1), rectPath.get(2), ipRefObject)) {
					return new IntersectionResult(false, loc);
				}
				return new IntersectionResult(true, Location.right);
			case bottom :
				if (getSegmentIntersection(p, p2, rectPath.get(2), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(true, loc);
				}
				if (p.x < rectPath.get(3).x && getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(true, Location.left);
				}
				if (p.x <= rectPath.get(2).x || !getSegmentIntersection(p, p2, rectPath.get(1), rectPath.get(2), ipRefObject)) {
					return new IntersectionResult(false, loc);
				}
				return new IntersectionResult(true, Location.right);
			default :
				if (getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(true, Location.left);
				}
				if (getSegmentIntersection(p, p2, rectPath.get(0), rectPath.get(1), ipRefObject)) {
					return new IntersectionResult(true, Location.top);
				}
				if (getSegmentIntersection(p, p2, rectPath.get(1), rectPath.get(2), ipRefObject)) {
					return new IntersectionResult(true, Location.right);
				}
				if (!getSegmentIntersection(p, p2, rectPath.get(2), rectPath.get(3), ipRefObject)) {
					return new IntersectionResult(false, loc);
				}
				return new IntersectionResult(true, Location.bottom);
		}
	}

	protected NextLocationResult getNextLocation(Path64 path, Location loc, int i, int highI) {
		switch (loc) {
			case left :
				while (i <= highI && path.get(i).x <= rect_.left) {
					i++;
				}
				if (i <= highI) {
					if (path.get(i).x >= rect_.right) {
						loc = Location.right;
					} else if (path.get(i).y <= rect_.top) {
						loc = Location.top;
					} else if (path.get(i).y >= rect_.bottom) {
						loc = Location.bottom;
					} else {
						loc = Location.inside;
					}
				}
				break;
			case top :
				while (i <= highI && path.get(i).y <= rect_.top) {
					i++;
				}
				if (i <= highI) {
					if (path.get(i).y >= rect_.bottom) {
						loc = Location.bottom;
					} else if (path.get(i).x <= rect_.left) {
						loc = Location.left;
					} else if (path.get(i).x >= rect_.right) {
						loc = Location.right;
					} else {
						loc = Location.inside;
					}
				}
				break;
			case right :
				while (i <= highI && path.get(i).x >= rect_.right) {
					i++;
				}
				if (i <= highI) {
					if (path.get(i).x <= rect_.left) {
						loc = Location.left;
					} else if (path.get(i).y <= rect_.top) {
						loc = Location.top;
					} else if (path.get(i).y >= rect_.bottom) {
						loc = Location.bottom;
					} else {
						loc = Location.inside;
					}
				}
				break;
			case bottom :
				while (i <= highI && path.get(i).y >= rect_.bottom) {
					i++;
				}
				if (i <= highI) {
					if (path.get(i).y <= rect_.top) {
						loc = Location.top;
					} else if (path.get(i).x <= rect_.left) {
						loc = Location.left;
					} else if (path.get(i).x >= rect_.right) {
						loc = Location.right;
					} else {
						loc = Location.inside;
					}
				}
				break;
			case inside :
				while (i <= highI) {
					Point64 pt = path.get(i);
					if (pt.x < rect_.left) {
						loc = Location.left;
						break;
					} else if (pt.x > rect_.right) {
						loc = Location.right;
						break;
					} else if (pt.y > rect_.bottom) {
						loc = Location.bottom;
						break;
					} else if (pt.y < rect_.top) {
						loc = Location.top;
						break;
					} else {
						add(pt);
						i++;
						continue;
					}
				}
				break;
		}
		return new NextLocationResult(loc, i);
	}

	private static boolean startLocsAreClockwise(List<Location> locs) {
		int res = 0;
		for (int i = 1; i < locs.size(); i++) {
			int d = locs.get(i).ordinal() - locs.get(i - 1).ordinal();
			switch (d) {
				case -1 :
					res--;
					break;
				case 1 :
					res++;
					break;
				case -3 :
					res++;
					break;
				case 3 :
					res--;
					break;
			}
		}
		return res > 0;
	}

	protected void executeInternal(Path64 path) {
		if (path.size() < 3 || rect_.isEmpty()) {
			return;
		}

		// ––– setup
		List<Location> startLocs = new ArrayList<>();
		Location firstCross = Location.inside;
		Location crossingLoc = Location.inside;
		Location prev = Location.inside;

		int highI = path.size() - 1;
		Location loc = Location.inside;

		// find the location of the last point
		LocationResult locRes = getLocation(rect_, path.get(highI));
		loc = locRes.location;
		if (!locRes.outside) {
			prev = loc;
			int j = highI - 1;
			LocationResult prevLocRes = new LocationResult(false, prev);
			while (j >= 0) {
				prevLocRes = getLocation(rect_, path.get(j));
				if (prevLocRes.outside) {
					break;
				}
				j--;
			}
			if (j < 0) {
				// never touched the rect at all
				for (Point64 pt : path) {
					add(pt);
				}
				return;
			}
			prev = prevLocRes.location;
			if (prev == Location.inside) {
				loc = Location.inside;
			}
		}

		// **capture the very first loc** for the tail‐end test
		Location startingLoc = loc;

		// ––– main loop
		int i = 0;
		while (i <= highI) {
			prev = loc;
			Location prevCrossLoc = crossingLoc;

			// advance i to the next index where the rect‐location changes
			NextLocationResult nextLoc = getNextLocation(path, loc, i, highI);
			loc = nextLoc.location;
			i = nextLoc.index;
			if (i > highI) {
				break;
			}

			// current segment runs from path[i-1] to path[i]
			Point64 prevPt = (i == 0) ? path.get(highI) : path.get(i - 1);
			crossingLoc = loc;

			// see if that segment hits the rectangle boundary
			Point64 ipRefObject = new Point64();
			IntersectionResult crossRes = getIntersection(rectPath_, path.get(i), prevPt, crossingLoc, ipRefObject);
			if (!crossRes.intersects) {
				// still entirely outside
				crossingLoc = crossRes.location;
				if (prevCrossLoc == Location.inside) {
					boolean cw = isClockwise(prev, loc, prevPt, path.get(i), mp_);
					do {
						startLocs.add(prev);
						prev = getAdjacentLocation(prev, cw);
					} while (prev != loc);
					crossingLoc = prevCrossLoc;
				} else if (prev != Location.inside && prev != loc) {
					boolean cw = isClockwise(prev, loc, prevPt, path.get(i), mp_);
					do {
						prev = addCorner(prev, cw);
					} while (prev != loc);
				}

				// **only place we increment i in the no‐intersection case**
				i++;
				continue;
			}

			// we *did* intersect
			crossingLoc = crossRes.location;
			Point64 ip = ipRefObject;

			if (loc == Location.inside) {
				// entering rectangle
				if (firstCross == Location.inside) {
					firstCross = crossingLoc;
					startLocs.add(prev);
				} else if (prev != crossingLoc) {
					boolean cw = isClockwise(prev, crossingLoc, prevPt, path.get(i), mp_);
					do {
						prev = addCorner(prev, cw);
					} while (prev != crossingLoc);
				}
			} else if (prev != Location.inside) {
				// passing all the way through
				Point64 ip2RefObject = new Point64();
				Location newLoc = getIntersection(rectPath_, prevPt, path.get(i), prev, ip2RefObject).location;

				if (prevCrossLoc != Location.inside && prevCrossLoc != newLoc) {
					addCorner(prevCrossLoc, newLoc);
				}
				if (firstCross == Location.inside) {
					firstCross = newLoc;
					startLocs.add(prev);
				}
				loc = crossingLoc;
				add(ip2RefObject);

				if (ip.equals(ip2RefObject)) {
					// it's very likely that path[i] is on rect
					loc = getLocation(rect_, path.get(i)).location;
					addCorner(crossingLoc, loc);
					crossingLoc = loc;
					continue;
				}
			} else {
				// exiting rectangle
				loc = crossingLoc;
				if (firstCross == Location.inside) {
					firstCross = crossingLoc;
				}
			}

			// add the intersection point
			add(ip);

			// no other explicit i++ here; getNextLocation will advance on the next loop
		}

		// ––– tail‐end logic (unchanged)
		if (firstCross == Location.inside) {
			// never intersected
			if (startingLoc == Location.inside || !pathBounds_.contains(rect_) || !path1ContainsPath2(path, rectPath_)) {
				return;
			}

			boolean cw = startLocsAreClockwise(startLocs);
			for (int j = 0; j < 4; j++) {
				int k = cw ? j : 3 - j;
				add(rectPath_.get(k));
				addToEdge(edges_[k * 2], results_.get(0));
			}
		} else if (loc != Location.inside && (loc != firstCross || startLocs.size() > 2)) {
			if (!startLocs.isEmpty()) {
				prev = loc;
				for (Location loc2 : startLocs) {
					if (prev == loc2) {
						continue;
					}
					addCorner(prev, headingClockwise(prev, loc2));
					prev = loc2;
				}
				loc = prev;
			}
			if (loc != firstCross) {
				loc = addCorner(loc, headingClockwise(loc, firstCross));
			}
		}
	}

	public Paths64 execute(List<Path64> paths) {
		Paths64 res = new Paths64();
		if (rect_.isEmpty()) {
			return res;
		}
		for (Path64 path : paths) {
			if (path.size() < 3) {
				continue;
			}
			pathBounds_ = Clipper.getBounds(path);
			if (!rect_.intersects(pathBounds_)) {
				continue;
			}
			if (rect_.contains(pathBounds_)) {
				// copied, so that editing the solution can't change the input
				Path64 copy = new Path64(path.size());
				for (Point64 pt : path) {
					copy.add(new Point64(pt));
				}
				res.add(copy);
				continue;
			}
			executeInternal(path);
			checkEdges();
			for (int i = 0; i < 4; i++) {
				tidyEdgePair(i, edges_[i * 2], edges_[i * 2 + 1]);
			}
			for (OutPt2 op : results_) {
				Path64 tmp = getPath(op);
				if (!tmp.isEmpty()) {
					res.add(tmp);
				}
			}
			results_.clear();
			for (int i = 0; i < 8; i++) {
				edges_[i].clear();
			}
		}
		return res;
	}

	private void checkEdges() {
		for (int i = 0; i < results_.size(); i++) {
			OutPt2 op = results_.get(i);
			if (op == null) {
				continue;
			}
			OutPt2 o2 = op;
			do {
				if (InternalClipper.isCollinear(o2.prev.pt, o2.pt, o2.next.pt)) {
					if (o2 == op) {
						o2 = unlinkOpBack(o2);
						if (o2 == null) {
							break;
						}
						op = o2.prev;
					} else {
						o2 = unlinkOpBack(o2);
						if (o2 == null) {
							break;
						}
					}
				} else {
					o2 = o2.next;
				}
			} while (o2 != op);
			if (o2 == null) {
				results_.set(i, null);
				continue;
			}
			results_.set(i, op);
			int e1 = getEdgesForPt(op.prev.pt, rect_);
			o2 = op;
			do {
				int e2 = getEdgesForPt(o2.pt, rect_);
				if (e2 != 0 && o2.edge == null) {
					int comb = e1 & e2;
					for (int j = 0; j < 4; j++) {
						if ((comb & (1 << j)) == 0) {
							continue;
						}
						if (isHeadingClockwise(o2.prev.pt, o2.pt, j)) {
							addToEdge(edges_[j * 2], o2);
						} else {
							addToEdge(edges_[j * 2 + 1], o2);
						}
					}
				}
				e1 = e2;
				o2 = o2.next;
			} while (o2 != op);
		}
	}

	private void tidyEdgePair(int idx, List<OutPt2> cw, List<OutPt2> ccw) {
		if (ccw.isEmpty()) {
			return;
		}
		boolean isH = (idx == 1 || idx == 3);
		boolean cwL = (idx == 1 || idx == 2);
		int i = 0, j = 0;
		while (i < cw.size()) {
			OutPt2 p1 = cw.get(i);
			if (p1 == null || p1.next == p1.prev) {
				cw.set(i, null);
				j = 0;
				i++;
				continue;
			}
			while (j < ccw.size() && (ccw.get(j) == null || ccw.get(j).next == ccw.get(j).prev)) {
				j++;
			}
			if (j == ccw.size()) {
				i++;
				j = 0;
				continue;
			}
			OutPt2 p2, p1a, p2a;
			if (cwL) {
				p1 = cw.get(i).prev;
				p1a = cw.get(i);
				p2 = ccw.get(j);
				p2a = ccw.get(j).prev;
			} else {
				p1 = cw.get(i);
				p1a = cw.get(i).prev;
				p2 = ccw.get(j).prev;
				p2a = ccw.get(j);
			}
			if ((isH && !hasHorzOverlap(p1.pt, p1a.pt, p2.pt, p2a.pt)) || (!isH && !hasVertOverlap(p1.pt, p1a.pt, p2.pt, p2a.pt))) {
				j++;
				continue;
			}
			boolean rejoin = cw.get(i).ownerIdx != ccw.get(j).ownerIdx;
			if (rejoin) {
				results_.set(p2.ownerIdx, null);
				setNewOwner(p2, p1.ownerIdx);
			}
			if (cwL) {
				p1.next = p2;
				p2.prev = p1;
				p1a.prev = p2a;
				p2a.next = p1a;
			} else {
				p1.prev = p2;
				p2.next = p1;
				p1a.next = p2a;
				p2a.prev = p1a;
			}
			if (!rejoin) {
				int ni = results_.size();
				results_.add(p1a);
				setNewOwner(p1a, ni);
			}
			OutPt2 o, o2;
			if (cwL) {
				o = p2;
				o2 = p1a;
			} else {
				o = p1;
				o2 = p2a;
			}
			results_.set(o.ownerIdx, o);
			results_.set(o2.ownerIdx, o2);
			boolean oL, o2L;
			if (isH) {
				oL = o.pt.x > o.prev.pt.x;
				o2L = o2.pt.x > o2.prev.pt.x;
			} else {
				oL = o.pt.y > o.prev.pt.y;
				o2L = o2.pt.y > o2.prev.pt.y;
			}
			if (o.next == o.prev || o.pt.equals(o.prev.pt)) {
				if (o2L == cwL) {
					cw.set(i, o2);
					ccw.set(j++, null);
				} else {
					ccw.set(j, o2);
					cw.set(i++, null);
				}
			} else if (o2.next == o2.prev || o2.pt.equals(o2.prev.pt)) {
				if (oL == cwL) {
					cw.set(i, o);
					ccw.set(j++, null);
				} else {
					ccw.set(j, o);
					cw.set(i++, null);
				}
			} else if (oL == o2L) {
				if (oL == cwL) {
					cw.set(i, o);
					uncoupleEdge(o2);
					addToEdge(cw, o2);
					ccw.set(j++, null);
				} else {
					cw.set(i++, null);
					ccw.set(j, o2);
					uncoupleEdge(o);
					addToEdge(ccw, o);
					j = 0;
				}
			} else {
				if (oL == cwL) {
					cw.set(i, o);
				} else {
					ccw.set(j, o);
				}
				if (o2L == cwL) {
					cw.set(i, o2);
				} else {
					ccw.set(j, o2);
				}
			}
		}
	}

	private static Path64 getPath(OutPt2 op) {
		Path64 res = new Path64();
		if (op == null || op.prev == op.next) {
			return res;
		}
		OutPt2 start = op.next;
		while (start != null && start != op) {
			if (InternalClipper.isCollinear(start.prev.pt, start.pt, start.next.pt)) {
				op = start.prev;
				start = unlinkOp(start);
			} else {
				start = start.next;
			}
		}
		if (start == null) {
			return new Path64();
		}
		res.add(new Point64(op.pt));
		OutPt2 p2 = op.next;
		while (p2 != op) {
			res.add(new Point64(p2.pt));
			p2 = p2.next;
		}
		return res;
	}

	class OutPt2 {
		public OutPt2 next;
		public OutPt2 prev;
		public Point64 pt;
		public int ownerIdx;
		public List<OutPt2> edge;

		public OutPt2(Point64 pt) {
			this.pt = pt;
		}
	}
}
