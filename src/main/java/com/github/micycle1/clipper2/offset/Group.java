package com.github.micycle1.clipper2.offset;

import java.util.ArrayList;
import java.util.List;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.Point64;

class Group {

	Paths64 inPaths;
	JoinType joinType;
	EndType endType;
	/** The exact area of each path in a polygon group */
	List<ExactArea> areas = new ArrayList<>();
	/** Index of the largest closed path */
	int outerIdx;
	/** Sign of the largest closed path's area, 0 if none */
	int outerSign;
	/** Flags holes that no outer encloses, null if there are none */
	boolean[] isStray;
	boolean isReversed;
	/**
	 * The input reached beyond the coordinate range, and inPaths holds it saturated
	 */
	boolean outOfRange;

	Group(Paths64 paths, JoinType joinType) {
		this(paths, joinType, EndType.Polygon);
	}

	Group(Paths64 paths, JoinType joinType, EndType endType) {
		this.joinType = joinType;
		this.endType = endType;

		// the offset's integer arithmetic can overflow beyond the coordinate range, so
		// such input is saturated before any geometry reads it, and execute() fails
		// unless clampToRange accepts it
		outOfRange = ClipperOffset.IsOutOfRange(paths);
		if (outOfRange) {
			Paths64 saturated = new Paths64(paths.size());
			for (Path64 path : paths) {
				saturated.add(new Path64(path));
			}
			ClipperOffset.SaturateToCoordRange(saturated);
			paths = saturated;
		}

		boolean isJoined = ((endType == EndType.Polygon) || (endType == EndType.Joined));
		inPaths = new Paths64(paths.size());

		for (Path64 path : paths) {
			// the offset code assumes every path has at least one vertex
			if (!path.isEmpty()) {
				inPaths.add(Clipper.stripDuplicates(path, isJoined));
			}
		}

		if (endType != EndType.Polygon) {
			return;
		}

		// sizes compare exactly, so paths of nearly equal size rank the same however
		// they're wound. The first path wins a tie.
		ExactArea largest = null;
		for (int i = 0; i < inPaths.size(); i++) {
			ExactArea area = new ExactArea(inPaths.get(i));
			areas.add(area);
			if (area.sign != 0 && (largest == null || area.compareMagnitude(largest) > 0)) {
				largest = area;
				outerSign = area.sign;
				outerIdx = i;
			}
		}
	}

	boolean isStray(int pathIdx) {
		return isStray != null && isStray[pathIdx];
	}

	/**
	 * A path's area, exactly, as its sign and the high and low halves of twice its
	 * magnitude.
	 */
	static final class ExactArea {

		final int sign;
		private final long high; // unsigned
		private final long low; // unsigned

		ExactArea(Path64 path) {
			// the shoelace sum may wrap around on the way, but it ends exact whenever twice
			// the area fits in 127 bits, as it does within Clipper's coordinate range unless
			// the path winds around often
			long hi = 0, lo = 0;

			Point64 prev = path.get(path.size() - 1);
			for (Point64 pt : path) {
				// hi:lo += prev.x * pt.y
				long productLo = prev.x * pt.y;
				lo += productLo;
				hi += InternalClipper.multiplyHigh(prev.x, pt.y) + (Long.compareUnsigned(lo, productLo) < 0 ? 1 : 0);
				// hi:lo -= pt.x * prev.y
				productLo = pt.x * prev.y;
				hi -= InternalClipper.multiplyHigh(pt.x, prev.y) + (Long.compareUnsigned(lo, productLo) < 0 ? 1 : 0);
				lo -= productLo;
				prev = pt;
			}

			if (hi < 0) {
				sign = -1;
				lo = -lo;
				hi = ~hi + (lo == 0 ? 1 : 0);
			} else {
				sign = (hi != 0 || lo != 0) ? 1 : 0;
			}
			high = hi;
			low = lo;
		}

		int compareMagnitude(ExactArea other) {
			final int cmp = Long.compareUnsigned(high, other.high);
			return cmp != 0 ? cmp : Long.compareUnsigned(low, other.low);
		}
	}

}
