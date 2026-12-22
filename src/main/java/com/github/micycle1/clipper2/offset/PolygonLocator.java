package com.github.micycle1.clipper2.offset;

import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.engine.PointInPolygonResult;

/**
 * Locates points in a set of polygons. A large polygon gets an edge index on its
 * first use, since many small paths may be tested against it.
 */
final class PolygonLocator {

	private final PolygonIndex[] indexes;

	PolygonLocator(int count) {
		indexes = new PolygonIndex[count];
	}

	PointInPolygonResult locate(Point64 pt, Path64 polygon, int polygonIdx) {
		if (polygon.size() < 64) {
			return InternalClipper.pointInPolygon(pt, polygon);
		}
		if (indexes[polygonIdx] == null) {
			indexes[polygonIdx] = new PolygonIndex(polygon);
		}
		return indexes[polygonIdx].locate(pt);
	}

}
