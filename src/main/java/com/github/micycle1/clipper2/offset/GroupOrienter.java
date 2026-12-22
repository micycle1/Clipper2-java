package com.github.micycle1.clipper2.offset;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.Rect64;
import com.github.micycle1.clipper2.engine.PointInPolygonResult;

/**
 * Decides which groups are 'reversed', and which of their holes are stray.
 * <p>
 * A group's outers share the orientation of its largest closed path, which a
 * hole touching its outer or a stray sliver left by clipping can't outweigh.
 * Flagging groups as 'reversed' (negating delta etc.) is much more efficient
 * than reversing every path.
 */
final class GroupOrienter {

	private static final class PathRef {
		final Group group;
		final int groupIdx;
		final int pathIdx;
		final Path64 path;
		final Group.ExactArea area;

		PathRef(Group group, int groupIdx, int pathIdx) {
			this.group = group;
			this.groupIdx = groupIdx;
			this.pathIdx = pathIdx;
			this.path = group.inPaths.get(pathIdx);
			this.area = group.areas.get(pathIdx);
		}

		boolean isGroupsLargest() {
			return pathIdx == group.outerIdx;
		}

		boolean isOuter() {
			return (area.sign < 0) == group.isReversed;
		}
	}

	private final List<PathRef> paths = new ArrayList<>(); // every path with an area
	private final int[] groupEnds; // where each group's paths end in paths
	private final int[] outerRefs; // each group's largest path in paths
	private final boolean isMixed;
	private final boolean hasHoles;
	private Rect64[] bounds;
	private PolygonLocator locator;
	private BoundsTree tree;

	static void setGroupOrientations(List<Group> groups) {
		final GroupOrienter orienter = new GroupOrienter(groups);
		if (orienter.isMixed || orienter.hasHoles) {
			orienter.settle();
		}
	}

	private GroupOrienter(List<Group> groups) {
		groupEnds = new int[groups.size()];
		outerRefs = new int[groups.size()];
		boolean hasCcw = false, hasCw = false, holes = false;

		for (int i = 0; i < groups.size(); i++) {
			final Group g = groups.get(i);
			g.isReversed = g.outerSign < 0;
			g.isStray = null;
			hasCcw |= g.outerSign > 0;
			hasCw |= g.outerSign < 0;

			for (int j = 0; j < g.areas.size(); j++) {
				final int sign = g.areas.get(j).sign;
				if (sign == 0) {
					continue;
				}
				holes |= sign != g.outerSign;
				if (j == g.outerIdx) {
					outerRefs[i] = paths.size();
				}
				paths.add(new PathRef(g, i, j));
			}
			groupEnds[i] = paths.size();
		}

		// only a group wound against another can hold that group's holes
		isMixed = hasCcw && hasCw;
		hasHoles = holes;
	}

	/**
	 * A group wound against another holds that group's holes when its largest path
	 * lies inside one of that group's outers, and the innermost enclosing path
	 * decides, so a group inside another group's hole stays an island. A hole that
	 * no outer at least as large encloses is stray and contributes nothing, since
	 * offsetting it alone would leave the loops its concave joins add.
	 * <p>
	 * Each decision depends only on paths at least as large, so settling from the
	 * largest path down, with a group's own largest path first among equals, settles
	 * everything in one pass whatever the addPaths() order. Without mixed
	 * orientations no group turns into holes, so any order will do.
	 */
	private void settle() {
		final int count = paths.size();
		locator = new PolygonLocator(count);
		// only nesting needs the paths' bounds
		bounds = new Rect64[count];
		final Integer[] order = new Integer[count];
		for (int i = 0; i < count; i++) {
			bounds[i] = Clipper.getBounds(paths.get(i).path);
			order[i] = i;
		}

		if (isMixed) {
			// nb: a stable sort
			Arrays.sort(order, (a, b) -> {
				final int cmp = compareSizes(b, a);
				return cmp != 0 ? cmp : Boolean.compare(paths.get(b).isGroupsLargest(), paths.get(a).isGroupsLargest());
			});
		}

		for (int k : order) {
			final PathRef ref = paths.get(k);
			if (ref.isGroupsLargest()) {
				if (isMixed && isHoleOfAnotherGroup(k)) {
					ref.group.isReversed = !ref.group.isReversed;
					for (int i = ref.groupIdx > 0 ? groupEnds[ref.groupIdx - 1] : 0; i < groupEnds[ref.groupIdx]; i++) {
						getTree().setActive(i, paths.get(i).isOuter());
					}
				}
			} else if (!ref.isOuter() && !isEnclosed(k)) {
				if (ref.group.isStray == null) {
					ref.group.isStray = new boolean[ref.group.inPaths.size()];
				}
				ref.group.isStray[ref.pathIdx] = true;
			}
		}
	}

	private boolean isHoleOfAnotherGroup(int k) {
		final PathRef ref = paths.get(k);
		// a heap, since only the smallest few enclosers are usually needed
		final PriorityQueue<Integer> enclosers = new PriorityQueue<>(this::compareSizes);
		getTree().query(r -> r.contains(bounds[k]), i -> {
			final PathRef other = paths.get(i);
			if (other.group != ref.group && compareSizes(i, k) > 0 && !other.group.isStray(other.pathIdx)) {
				enclosers.add(i);
			}
		}, false);

		int innermost = -1;
		boolean isHole = false;

		while (!enclosers.isEmpty()) {
			final int i = enclosers.poll();
			if (innermost >= 0 && compareSizes(i, innermost) > 0) {
				break;
			}
			if (!isInside(ref.path, i)) {
				continue;
			}
			innermost = i;

			// the enclosing path must be one of its group's outers, wound against this group
			if (paths.get(i).isOuter() && paths.get(i).area.sign != ref.group.outerSign) {
				isHole = true;
			}
		}
		return isHole;
	}

	private boolean isEnclosed(int k) {
		final PathRef ref = paths.get(k);
		// a hole with a vertex inside an outer counts as enclosed, so one poking out
		// still cuts it
		final int ownOuter = outerRefs[ref.groupIdx];
		if (paths.get(ownOuter).isOuter() && hasVertexInside(ref.path, ownOuter)) {
			return true;
		}

		final boolean[] isEnclosed = { false };
		getTree().query(r -> !isEnclosed[0] && r.intersects(bounds[k]), i -> {
			if (compareSizes(i, k) >= 0) {
				isEnclosed[0] = hasVertexInside(ref.path, i);
			}
		}, true);
		return isEnclosed[0];
	}

	private int compareSizes(int a, int b) {
		return paths.get(a).area.compareMagnitude(paths.get(b).area);
	}

	/**
	 * The outers are active, so a hole looking for one skips the holes around it.
	 * Holes inside their own group's outer don't need the tree at all.
	 */
	private BoundsTree getTree() {
		if (tree == null) {
			tree = new BoundsTree(bounds);
			for (int i = 0; i < bounds.length; i++) {
				tree.setActive(i, paths.get(i).isOuter());
			}
		}
		return tree;
	}

	/**
	 * Returns true when path lies inside a container, judged by the first of its
	 * vertices that isn't on the container's edge. A path touching it at every
	 * vertex counts as inside.
	 */
	private boolean isInside(Path64 path, int container) {
		for (Point64 pt : path) {
			final PointInPolygonResult pip = locator.locate(pt, paths.get(container).path, container);
			if (pip != PointInPolygonResult.IsOn) {
				return pip == PointInPolygonResult.IsInside;
			}
		}
		return true;
	}

	/**
	 * Returns true when any vertex of path is inside a container, or all of them are
	 * on its edge.
	 */
	private boolean hasVertexInside(Path64 path, int container) {
		boolean allOn = true;
		for (Point64 pt : path) {
			final PointInPolygonResult pip = locator.locate(pt, paths.get(container).path, container);
			if (pip == PointInPolygonResult.IsInside) {
				return true;
			}
			if (pip == PointInPolygonResult.IsOutside) {
				allOn = false;
			}
		}
		return allOn;
	}

}
