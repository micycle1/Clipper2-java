package com.github.micycle1.clipper2.offset;

import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.Rect64;
import com.github.micycle1.clipper2.engine.PointInPolygonResult;

/**
 * Locates points in one polygon with the same result as pointInPolygon(), but
 * visits only the edges whose bounds hold the point, then those crossing the
 * point's y to its left. The even-odd parity of a point off the edges doesn't
 * depend on which ray counts the crossings.
 */
final class PolygonIndex {

	private final Path64 polygon;
	private final BoundsTree edges;

	PolygonIndex(Path64 polygon) {
		this.polygon = polygon;
		this.edges = new BoundsTree(edgeBounds(polygon));
	}

	PointInPolygonResult locate(Point64 pt) {
		final boolean[] isOn = { false };
		edges.query(r -> !isOn[0] && r.left <= pt.x && r.right >= pt.x && r.top <= pt.y && r.bottom >= pt.y,
				i -> isOn[0] = InternalClipper.crossProductSign(vertex(i), vertex(i + 1), pt) == 0, false);
		if (isOn[0]) {
			return PointInPolygonResult.IsOn;
		}

		// with a half-open rule, an edge lying along the ray never crosses it
		final boolean[] isInside = { false };
		edges.query(r -> r.left <= pt.x && r.top <= pt.y && r.bottom > pt.y, i -> {
			final Point64 a = vertex(i);
			final Point64 b = vertex(i + 1);
			final int d = InternalClipper.crossProductSign(a, b, pt);
			if ((a.y > pt.y) != (b.y > pt.y) && ((a.y < b.y) ? d < 0 : d > 0)) {
				isInside[0] = !isInside[0];
			}
		}, false);
		return isInside[0] ? PointInPolygonResult.IsInside : PointInPolygonResult.IsOutside;
	}

	private Point64 vertex(int i) {
		return polygon.get(i == polygon.size() ? 0 : i);
	}

	private static Rect64[] edgeBounds(Path64 polygon) {
		final Rect64[] result = new Rect64[polygon.size()];
		for (int i = 0; i < result.length; i++) {
			final Point64 a = polygon.get(i);
			final Point64 b = polygon.get(i + 1 == result.length ? 0 : i + 1);
			result[i] = new Rect64(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.max(a.x, b.x), Math.max(a.y, b.y));
		}
		return result;
	}

}
