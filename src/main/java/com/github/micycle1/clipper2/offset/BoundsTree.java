package com.github.micycle1.clipper2.offset;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

import com.github.micycle1.clipper2.core.Rect64;

/**
 * A static R-tree, packed by sorting the boxes into tiles. Tiling by rank rather
 * than by coordinate keeps it balanced however the boxes cluster. Boxes can be
 * marked active, and each node counts its active boxes, so a query for active
 * boxes skips whole subtrees of the others.
 */
final class BoundsTree {

	private static final int NODE_SIZE = 16;

	private final Rect64[] boxes;
	private final boolean[] isActive;
	private final List<Level> levels = new ArrayList<>();

	private static final class Node {
		final Rect64 bounds = new Rect64(false);
		final int first;
		final int count;
		int activeCount;

		Node(int first, int count) {
			this.first = first;
			this.count = count;
		}
	}

	/**
	 * Each node covers a run of items, which index the nodes of the level below, or
	 * the boxes, and parents maps each of those to the node covering it.
	 */
	private static final class Level {
		final int[] items;
		final int[] parents;
		final Node[] nodes;

		Level(Rect64[] rects) {
			items = tileOrder(rects);
			parents = new int[rects.length];
			nodes = new Node[tileCount(rects.length)];

			for (int n = 0; n < nodes.length; n++) {
				final int first = n * NODE_SIZE;
				final Node node = new Node(first, Math.min(NODE_SIZE, items.length - first));
				for (int i = first; i < first + node.count; i++) {
					final Rect64 r = rects[items[i]];
					node.bounds.left = Math.min(node.bounds.left, r.left);
					node.bounds.top = Math.min(node.bounds.top, r.top);
					node.bounds.right = Math.max(node.bounds.right, r.right);
					node.bounds.bottom = Math.max(node.bounds.bottom, r.bottom);
					parents[items[i]] = n;
				}
				nodes[n] = node;
			}
		}
	}

	BoundsTree(Rect64[] boxes) {
		this.boxes = boxes;
		isActive = new boolean[boxes.length];
		Rect64[] rects = boxes;

		while (rects.length > 0) {
			final Level level = new Level(rects);
			levels.add(level);
			if (level.nodes.length == 1) {
				break;
			}
			rects = new Rect64[level.nodes.length];
			for (int i = 0; i < rects.length; i++) {
				rects[i] = level.nodes[i].bounds;
			}
		}
	}

	void setActive(int box, boolean active) {
		if (isActive[box] == active) {
			return;
		}
		isActive[box] = active;
		int item = box;
		for (Level level : levels) {
			item = level.parents[item];
			level.nodes[item].activeCount += active ? 1 : -1;
		}
	}

	/**
	 * Calls fn with the index of every box that meets, or of every active one, where
	 * meets must also hold for every box enclosing one that it holds for.
	 */
	void query(Predicate<Rect64> meets, IntConsumer fn, boolean activeOnly) {
		if (levels.isEmpty()) {
			return;
		}

		final ArrayDeque<int[]> stack = new ArrayDeque<>(); // level and node
		stack.push(new int[] { levels.size() - 1, 0 });

		while (!stack.isEmpty()) {
			final int[] top = stack.pop();
			final Level level = levels.get(top[0]);
			final Node node = level.nodes[top[1]];

			if ((activeOnly && node.activeCount == 0) || !meets.test(node.bounds)) {
				continue;
			}

			for (int i = node.first; i < node.first + node.count; i++) {
				final int item = level.items[i];
				if (top[0] > 0) {
					stack.push(new int[] { top[0] - 1, item });
				} else if ((!activeOnly || isActive[item]) && meets.test(boxes[item])) {
					fn.accept(item);
				}
			}
		}
	}

	private static int tileCount(int count) {
		return (count + NODE_SIZE - 1) / NODE_SIZE;
	}

	/**
	 * Sorts by x into vertical slices about as many as there are tiles per slice,
	 * then by y.
	 */
	private static int[] tileOrder(Rect64[] rects) {
		final Integer[] order = new Integer[rects.length];
		for (int i = 0; i < order.length; i++) {
			order[i] = i;
		}
		final Comparator<Integer> byMidX = Comparator.comparingDouble(i -> rects[i].left / 2.0 + rects[i].right / 2.0);
		final Comparator<Integer> byMidY = Comparator.comparingDouble(i -> rects[i].top / 2.0 + rects[i].bottom / 2.0);
		Arrays.sort(order, byMidX);
		final int tiles = tileCount(rects.length);
		final int slices = (int) Math.ceil(Math.sqrt(tiles));
		final int sliceLen = ((tiles + slices - 1) / slices) * NODE_SIZE;

		for (int first = 0; first < order.length; first += sliceLen) {
			Arrays.sort(order, first, Math.min(first + sliceLen, order.length), byMidY);
		}

		final int[] result = new int[order.length];
		for (int i = 0; i < result.length; i++) {
			result[i] = order[i];
		}
		return result;
	}

}
