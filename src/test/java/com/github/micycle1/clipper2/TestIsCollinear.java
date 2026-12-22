package com.github.micycle1.clipper2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.github.micycle1.clipper2.core.ClipType;
import com.github.micycle1.clipper2.core.FillRule;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.engine.Clipper64;

class TestIsCollinear {

	private static void assertMulHi(String aHex, String bHex, String expectedHiHex) {
		long a = Long.parseUnsignedLong(aHex, 16);
		long b = Long.parseUnsignedLong(bHex, 16);
		long expectedHi = Long.parseUnsignedLong(expectedHiHex, 16);
		// the unsigned high half, from the signed one
		long hi = InternalClipper.multiplyHigh(a, b) + ((a >> 63) & b) + ((b >> 63) & a);
		assertEquals(expectedHi, hi);
	}

	@Test
	void testHiCalculation() {
		assertMulHi("51eaed81157de061", "3a271fb2745b6fe9", "129bbebdfae0464e");
		assertMulHi("3a271fb2745b6fe9", "51eaed81157de061", "129bbebdfae0464e");
		assertMulHi("c2055706a62883fa", "26c78bc79c2322cc", "1d640701d192519b");
		assertMulHi("26c78bc79c2322cc", "c2055706a62883fa", "1d640701d192519b");
		assertMulHi("874ddae32094b0de", "9b1559a06fdf83e0", "51f76c49563e5bfe");
		assertMulHi("9b1559a06fdf83e0", "874ddae32094b0de", "51f76c49563e5bfe");
		assertMulHi("81fb3ad3636ca900", "239c000a982a8da4", "12148e28207b83a3");
		assertMulHi("239c000a982a8da4", "81fb3ad3636ca900", "12148e28207b83a3");
		assertMulHi("4be0b4c5d2725c44", "990cd6db34a04c30", "2d5d1a4183fd6165");
		assertMulHi("990cd6db34a04c30", "4be0b4c5d2725c44", "2d5d1a4183fd6165");
		assertMulHi("978ec0c0433c01f6", "2df03d097966b536", "1b3251d91fe272a5");
		assertMulHi("2df03d097966b536", "978ec0c0433c01f6", "1b3251d91fe272a5");
		assertMulHi("49c5cbbcfd716344", "c489e3b34b007ad3", "38a32c74c8c191a4");
		assertMulHi("c489e3b34b007ad3", "49c5cbbcfd716344", "38a32c74c8c191a4");
		assertMulHi("d3361cdbeed655d5", "1240da41e324953a", "0f0f4fa11e7e8f2a");
		assertMulHi("1240da41e324953a", "d3361cdbeed655d5", "0f0f4fa11e7e8f2a");
		assertMulHi("51b854f8e71b0ae0", "6f8d438aae530af5", "239c04ee3c8cc248");
		assertMulHi("6f8d438aae530af5", "51b854f8e71b0ae0", "239c04ee3c8cc248");
		assertMulHi("bbecf7dbc6147480", "bb0f73d0f82e2236", "895170f4e9a216a7");
		assertMulHi("bb0f73d0f82e2236", "bbecf7dbc6147480", "895170f4e9a216a7");
	}

	@Test
	void testIsCollinear() {
		// A large integer not representable exactly by double.
		final long i = 9007199254740993L;
		Point64 pt1 = new Point64(0, 0);
		Point64 sharedPt = new Point64(i, i * 10);
		Point64 pt2 = new Point64(i * 10, i * 100);
		assertTrue(InternalClipper.isCollinear(pt1, sharedPt, pt2));
	}

	@Test
	void testIsCollinear2() { // see #831
		final long i = 0x4000000000000L;
		Path64 subject = new Path64(new Point64(-i, -i), new Point64(i, -i), new Point64(-i, i), new Point64(i, i));
		Clipper64 clipper = new Clipper64();
		clipper.addSubject(new Paths64(subject));
		Paths64 solution = new Paths64();
		clipper.execute(ClipType.Union, FillRule.EvenOdd, solution);
		assertEquals(2, solution.size());
	}

	@Test
	void testCompareProducts() {
		// the largest coordinate difference, and two products above 2^64 that differ
		// only in the low word
		final long m = 2 * InternalClipper.MAX_COORD64;
		final long p = (1L << 32) + 1;
		final long q = 1L << 32;

		assertEquals(-1, InternalClipper.multiplyHigh(-1, 1));
		assertEquals(1L << 62, InternalClipper.multiplyHigh(Long.MIN_VALUE, Long.MIN_VALUE));
		assertEquals(-(1L << 62), InternalClipper.multiplyHigh(Long.MIN_VALUE, Long.MAX_VALUE));
		assertEquals(InternalClipper.multiplyHigh(m, -m), InternalClipper.multiplyHigh(-m, m));

		assertEquals(0, InternalClipper.compareProducts(0, m, 0, -m));
		assertEquals(1, InternalClipper.compareProducts(0, 0, -1, 1));
		assertEquals(-1, InternalClipper.compareProducts(0, 0, 1, 1));
		assertEquals(0, InternalClipper.compareProducts(m, m, m, m));
		assertEquals(0, InternalClipper.compareProducts(-m, -m, m, m));
		assertEquals(0, InternalClipper.compareProducts(-m, m, m, -m));
		assertEquals(1, InternalClipper.compareProducts(m, m, m, m - 1));
		assertEquals(-1, InternalClipper.compareProducts(-m, m, m, 1 - m));
		assertEquals(-1, InternalClipper.compareProducts(-m, m, m, m));
		assertEquals(1, InternalClipper.compareProducts(m, m, -m, m));
		assertEquals(1, InternalClipper.compareProducts(p, p, q, q + 2));
		assertEquals(-1, InternalClipper.compareProducts(q, q + 2, p, p));
		assertEquals(-1, InternalClipper.compareProducts(-p, p, -q, q + 2));
		assertEquals(1, InternalClipper.compareProducts(-p, -p, q, -q - 2));
		assertEquals(0, InternalClipper.compareProducts(-p, p, p, -p));
	}

	@Test
	void testPerpendicDistKeepsPrecision() {
		// differences must be taken before converting to double, which can't hold these
		// coordinates exactly
		final long k = (1L << 60) + 1;
		assertEquals(9.0, Clipper.perpendicDistFromLineSqrd(new Point64(k + 5, k + 3), new Point64(k, k), new Point64(k + 10, k)));
	}
}
