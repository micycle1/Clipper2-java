package com.github.micycle1.clipper2;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import com.github.micycle1.clipper2.Clipper;
import com.github.micycle1.clipper2.core.FillRule;
import com.github.micycle1.clipper2.core.InternalClipper;
import com.github.micycle1.clipper2.core.Path64;
import com.github.micycle1.clipper2.core.Paths64;
import com.github.micycle1.clipper2.core.PathsD;
import com.github.micycle1.clipper2.core.Point64;
import com.github.micycle1.clipper2.core.PointD;
import com.github.micycle1.clipper2.core.Rect64;
import com.github.micycle1.clipper2.engine.PointInPolygonResult;
import com.github.micycle1.clipper2.offset.ClipperOffset;
import com.github.micycle1.clipper2.offset.DeltaCallback64;
import com.github.micycle1.clipper2.offset.EndType;
import com.github.micycle1.clipper2.offset.JoinType;

class TestOffsets {

	@Test
	void TestOffsets2() { // see #448 & #456
		double scale = 10, delta = 10 * scale, arc_tol = 0.25 * scale;

		Paths64 subject = new Paths64();
		Paths64 solution = new Paths64();
		ClipperOffset c = new ClipperOffset();
		subject.add(Clipper.makePath(new long[] { 50, 50, 100, 50, 100, 150, 50, 150, 0, 100 }));

		subject = Clipper.scalePaths(subject, scale);

		c.addPaths(subject, JoinType.Round, EndType.Polygon);
		c.setArcTolerance(arc_tol);
		c.execute(delta, solution);

		double min_dist = delta * 2;
		double max_dist = 0;

		for (Point64 subjPt : subject.get(0)) {
			Point64 prevPt = solution.get(0).get(solution.get(0).size() - 1);
			for (Point64 pt : solution.get(0)) {
				Point64 mp = midPoint(prevPt, pt);
				double d = distance(mp, subjPt);
				if (d < delta * 2) {
					if (d < min_dist)
						min_dist = d;
					if (d > max_dist)
						max_dist = d;
				}
				prevPt = pt;
			}
		}

		assertTrue(min_dist + 1 >= delta - arc_tol); // +1 for rounding errors
		assertTrue(solution.get(0).size() <= 21);
	}

	@Test
	void TestOffsets3() { // see #424
		Paths64 subjects = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 1525311078, 1352369439, 1526632284, 1366692987, 1519397110, 1367437476, 1520246456,
				1380177674, 1520613458, 1385913385, 1517383844, 1386238444, 1517771817, 1392099983, 1518233190, 1398758441, 1518421934, 1401883197, 1518694564,
				1406612275, 1520267428, 1430289121, 1520770744, 1438027612, 1521148232, 1443438264, 1521441833, 1448964260, 1521683005, 1452518932, 1521819320,
				1454374912, 1527943004, 1454154711, 1527649403, 1448523858, 1535901696, 1447989084, 1535524209, 1442788147, 1538953052, 1442463089, 1541553521,
				1442242888, 1541459149, 1438855987, 1538764308, 1439076188, 1538575565, 1436832236, 1538764308, 1436832236, 1536509870, 1405374956, 1550497874,
				1404347351, 1550214758, 1402428457, 1543818445, 1402868859, 1543734559, 1402124370, 1540672717, 1402344571, 1540473487, 1399995761, 1524996506,
				1400981422, 1524807762, 1398223667, 1530092585, 1397898609, 1531675935, 1397783265, 1531392819, 1394920653, 1529809469, 1395025510, 1529348096,
				1388880855, 1531099218, 1388660654, 1530826588, 1385158410, 1532955197, 1384938209, 1532661596, 1379003269, 1532472852, 1376235028, 1531277476,
				1376350372, 1530050642, 1361806623, 1599487345, 1352704983, 1602758902, 1378489467, 1618990858, 1376350372, 1615058698, 1344085688, 1603230761,
				1345700495, 1598648484, 1346329641, 1598931599, 1348667965, 1596698132, 1348993024, 1595775386, 1342722540 })));

		Paths64 solution = Clipper.inflatePaths(subjects, -209715, JoinType.Miter, EndType.Polygon);
		assertTrue(solution.get(0).size() - subjects.get(0).size() <= 1);
	}

	@Test
	void TestOffsets4() { // see #482
		Paths64 paths = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 0, 0, 20000, 200, 40000, 0, 40000, 50000, 0, 50000, 0, 0 })));
		Paths64 solution = Clipper.inflatePaths(paths, -5000, JoinType.Square, EndType.Polygon);
		assertEquals(5, solution.get(0).size());

		paths = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 0, 0, 20000, 400, 40000, 0, 40000, 50000, 0, 50000, 0, 0 })));
		solution = Clipper.inflatePaths(paths, -5000, JoinType.Square, EndType.Polygon);
		assertEquals(5, solution.get(0).size());

		paths = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 0, 0, 20000, 400, 40000, 0, 40000, 50000, 0, 50000, 0, 0 })));
		solution = Clipper.inflatePaths(paths, -5000, JoinType.Round, EndType.Polygon, 2, 100);
		assertTrue(solution.get(0).size() > 5);

		paths = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 0, 0, 20000, 1500, 40000, 0, 40000, 50000, 0, 50000, 0, 0 })));
		solution = Clipper.inflatePaths(paths, -5000, JoinType.Round, EndType.Polygon, 2, 100);
		assertTrue(solution.get(0).size() > 5);
	}

	@Test
	void TestOffsets6() {
		Path64 squarePath = Clipper.makePath(new long[] { 620, 620, -620, 620, -620, -620, 620, -620 });

		Path64 complexPath = Clipper.makePath(new long[] { 20, -277, 42, -275, 59, -272, 80, -266, 97, -261, 114, -254, 135, -243, 149, -235, 167, -222, 182,
				-211, 197, -197, 212, -181, 223, -167, 234, -150, 244, -133, 253, -116, 260, -99, 267, -78, 272, -61, 275, -40, 278, -18, 276, -39, 272, -61,
				267, -79, 260, -99, 253, -116, 245, -133, 235, -150, 223, -167, 212, -181, 197, -197, 182, -211, 168, -222, 152, -233, 135, -243, 114, -254, 97,
				-261, 80, -267, 59, -272, 42, -275, 20, -278 });

		Paths64 subjects = new Paths64(Arrays.asList(squarePath, complexPath));

		final double offset = -50;
		ClipperOffset offseter = new ClipperOffset();

		offseter.addPaths(subjects, JoinType.Round, EndType.Polygon);
		Paths64 solution = new Paths64();
		offseter.execute(offset, solution);

		assertEquals(2, solution.size());

		double area = Clipper.area(solution.get(1));
		assertTrue(area < -47500);
	}

	@Test
	void TestOffsets7() { // (#593 & #715)
		Paths64 solution;
		Paths64 subject = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 0, 0, 100, 0, 100, 100, 0, 100 })));

		solution = Clipper.inflatePaths(subject, -50, JoinType.Miter, EndType.Polygon);
		assertEquals(0, solution.size());

		subject.add(Clipper.makePath(new long[] { 40, 60, 60, 60, 60, 40, 40, 40 }));
		solution = Clipper.inflatePaths(subject, 10, JoinType.Miter, EndType.Polygon);
		assertEquals(1, solution.size());

		Collections.reverse(subject.get(0));
		Collections.reverse(subject.get(1));
		solution = Clipper.inflatePaths(subject, 10, JoinType.Miter, EndType.Polygon);
		assertEquals(1, solution.size());

		subject = new Paths64(Arrays.asList(subject.get(0)));
		solution = Clipper.inflatePaths(subject, -50, JoinType.Miter, EndType.Polygon);
		assertEquals(0, solution.size());
	}

	@Test
	void TestOffsets8() { // (#724)
		Paths64 subject = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 91759700, -49711991, 83886095, -50331657, -872415388, -50331657, -880288993,
				-49711991, -887968725, -47868251, -895265482, -44845834, -901999593, -40719165, -908005244, -35589856, -913134553, -29584205, -917261224,
				-22850094, -920283639, -15553337, -922127379, -7873605, -922747045, 0, -922747045, 1434498600, -922160557, 1442159790, -920414763, 1449642437,
				-917550346, 1456772156, -913634061, 1463382794, -908757180, 1469320287, -903033355, 1474446264, -896595982, 1478641262, -889595081, 1481807519,
				-882193810, 1483871245, -876133965, 1484596521, -876145751, 1484713389, -875781839, 1485061090, -874690056, 1485191762, -874447580, 1485237014,
				-874341490, 1485264094, -874171960, 1485309394, -873612294, 1485570372, -873201878, 1485980788, -872941042, 1486540152, -872893274, 1486720070,
				-872835064, 1487162210, -872834788, 1487185500, -872769052, 1487406000, -872297948, 1487583168, -871995958, 1487180514, -871995958, 1486914040,
				-871908872, 1486364208, -871671308, 1485897962, -871301302, 1485527956, -870835066, 1485290396, -870285226, 1485203310, -868659019, 1485203310,
				-868548443, 1485188472, -868239649, 1484791011, -868239527, 1484783879, -838860950, 1484783879, -830987345, 1484164215, -823307613, 1482320475,
				-816010856, 1479298059, -809276745, 1475171390, -803271094, 1470042081, -752939437, 1419710424, -747810128, 1413704773, -743683459, 1406970662,
				-740661042, 1399673904, -738817302, 1391994173, -738197636, 1384120567, -738197636, 1244148246, -738622462, 1237622613, -739889768, 1231207140,
				-802710260, 995094494, -802599822, 995052810, -802411513, 994586048, -802820028, 993050638, -802879992, 992592029, -802827240, 992175479,
				-802662144, 991759637, -802578556, 991608039, -802511951, 991496499, -801973473, 990661435, -801899365, 990554757, -801842657, 990478841,
				-801770997, 990326371, -801946911, 989917545, -801636397, 989501855, -801546099, 989389271, -800888669, 988625013, -800790843, 988518907,
				-800082405, 987801675, -799977513, 987702547, -799221423, 987035738, -799109961, 986944060, -798309801, 986330832, -798192297, 986247036,
				-797351857, 985690294, -797228867, 985614778, -796352124, 985117160, -796224232, 985050280, -795315342, 984614140, -795183152, 984556216,
				-794246418, 984183618, -794110558, 984134924, -793150414, 983827634, -793011528, 983788398, -792032522, 983547874, -791891266, 983518284,
				-790898035, 983345662, -790755079, 983325856, -789752329, 983221956, -789608349, 983212030, -787698545, 983146276, -787626385, 983145034,
				-536871008, 983145034, -528997403, 982525368, -521317671, 980681627, -514020914, 977659211, -507286803, 973532542, -501281152, 968403233,
				-496151843, 962397582, -492025174, 955663471, -489002757, 948366714, -487159017, 940686982, -486539351, 932813377, -486539351, 667455555,
				-486537885, 667377141, -486460249, 665302309, -486448529, 665145917, -486325921, 664057737, -486302547, 663902657, -486098961, 662826683,
				-486064063, 662673784, -485780639, 661616030, -485734413, 661466168, -485372735, 660432552, -485315439, 660286564, -484877531, 659282866,
				-484809485, 659141568, -484297795, 658173402, -484219379, 658037584, -483636768, 657110363, -483548422, 656980785, -482898150, 656099697,
				-482800368, 655977081, -482086070, 655147053, -481979398, 655032087, -481205068, 654257759, -481090104, 654151087, -480260074, 653436789,
				-480137460, 653339007, -479256372, 652688735, -479126794, 652600389, -478199574, 652017779, -478063753, 651939363, -477095589, 651427672,
				-476954289, 651359626, -475950593, 650921718, -475804605, 650864422, -474770989, 650502744, -474621127, 650456518, -473563373, 650173094,
				-473410475, 650138196, -472334498, 649934610, -472179420, 649911236, -471091240, 649788626, -470934848, 649776906, -468860016, 649699272,
				-468781602, 649697806, -385876037, 649697806, -378002432, 649078140, -370322700, 647234400, -363025943, 644211983, -356291832, 640085314,
				-350286181, 634956006, -345156872, 628950354, -341030203, 622216243, -338007786, 614919486, -336164046, 607239755, -335544380, 599366149,
				-335544380, 571247184, -335426942, 571236100, -335124952, 570833446, -335124952, 569200164, -335037864, 568650330, -334800300, 568184084,
				-334430294, 567814078, -333964058, 567576517, -333414218, 567489431, -331787995, 567489431, -331677419, 567474593, -331368625, 567077133,
				-331368503, 567070001, -142068459, 567070001, -136247086, 566711605, -136220070, 566848475, -135783414, 567098791, -135024220, 567004957,
				-134451560, 566929159, -134217752, 566913755, -133983942, 566929159, -133411282, 567004957, -132665482, 567097135, -132530294, 567091859,
				-132196038, 566715561, -132195672, 566711157, -126367045, 567070001, -33554438, 567070001, -27048611, 566647761, -20651940, 565388127,
				-14471751, 563312231, -8611738, 560454902, 36793963, 534548454, 43059832, 530319881, 48621743, 525200596, 53354240, 519306071, 57150572,
				512769270, 59925109, 505737634, 61615265, 498369779, 62182919, 490831896, 62182919, 474237629, 62300359, 474226543, 62602349, 473823889,
				62602349, 472190590, 62689435, 471640752, 62926995, 471174516, 63297005, 470804506, 63763241, 470566946, 64313081, 470479860, 65939308,
				470479860, 66049884, 470465022, 66358678, 470067562, 66358800, 470060430, 134217752, 470060430, 134217752, 0, 133598086, -7873605, 131754346,
				-15553337, 128731929, -22850094, 124605260, -29584205, 119475951, -35589856, 113470300, -40719165, 106736189, -44845834, 99439432, -47868251,
				91759700, -49711991
		})));

		double offset = -50329979.277800001;
		double arc_tol = 5000;

		Paths64 solution = Clipper.inflatePaths(subject, offset, JoinType.Round, EndType.Polygon, 2, arc_tol);
		OffsetQual oq = getOffsetQuality(subject.get(0), solution.get(0), offset);
		double smallestDist = distance(oq.smallestInSub, oq.smallestInSol);
		double largestDist = distance(oq.largestInSub, oq.largestInSol);
		final double rounding_tolerance = 1.0;
		offset = Math.abs(offset);

		assertTrue(offset - smallestDist - rounding_tolerance <= arc_tol);
		assertTrue(largestDist - offset - rounding_tolerance <= arc_tol);
	}

	@Test
	void TestOffsets9() { // (#733)
		// solutions are positive whatever the subject's orientation, UNLESS
		// reverse_solution is set true in ClipperOffset's constructor

		// start subject's orientation positive ...
		Paths64 subject = new Paths64(Clipper.makePath(new long[] { 100, 100, 200, 100, 200, 400, 100, 400 }));
		Paths64 solution = Clipper.inflatePaths(subject, 50, JoinType.Miter, EndType.Polygon);
		assertEquals(1, solution.size());
		assertTrue(Clipper.isPositive(solution.get(0)));

		// reversing subject's orientation should not affect delta direction
		// (ie where positive deltas inflate).
		Collections.reverse(subject.get(0));
		solution = Clipper.inflatePaths(subject, 50, JoinType.Miter, EndType.Polygon);
		assertEquals(1, solution.size());
		assertTrue(Math.abs(Clipper.area(solution.get(0))) > Math.abs(Clipper.area(subject.get(0))));
		assertTrue(Clipper.isPositive(solution.get(0)));

		ClipperOffset co = new ClipperOffset(2, 0, false, true); // last param. reverses solution
		co.addPaths(subject, JoinType.Miter, EndType.Polygon);
		co.execute(50, solution);
		assertEquals(1, solution.size());
		assertTrue(Math.abs(Clipper.area(solution.get(0))) > Math.abs(Clipper.area(subject.get(0))));
		assertFalse(Clipper.isPositive(solution.get(0)));

		// add a hole (ie has reverse orientation to outer path)
		subject.add(Clipper.makePath(new long[] { 130, 130, 170, 130, 170, 370, 130, 370 }));
		solution = Clipper.inflatePaths(subject, 30, JoinType.Miter, EndType.Polygon);
		assertEquals(1, solution.size());
		assertTrue(Clipper.isPositive(solution.get(0)));

		co.clear(); // should still reverse solution orientation
		co.addPaths(subject, JoinType.Miter, EndType.Polygon);
		co.execute(30, solution);
		assertEquals(1, solution.size());
		assertTrue(Math.abs(Clipper.area(solution.get(0))) > Math.abs(Clipper.area(subject.get(0))));
		assertFalse(Clipper.isPositive(solution.get(0)));

		solution = Clipper.inflatePaths(subject, -15, JoinType.Miter, EndType.Polygon);
		assertEquals(0, solution.size());
	}

	@Test
	void TestOffsets10() { // see #715
		Paths64 subjects = new Paths64(Arrays.asList(Clipper.makePath(new long[] { 508685336, -435806096, 509492982, -434729201, 509615525, -434003092, 509615525,
				493372891, 509206033, 494655198, 508129138, 495462844, 507403029, 495585387, -545800889, 495585387, -547083196, 495175895, -547890842,
				494099000, -548013385, 493372891, -548013385, -434003092, -547603893, -435285399, -546526998, -436093045, -545800889, -436215588, 507403029,
				-436215588 }), Clipper.makePath(new long[] { 106954765, -62914568, 106795129, -63717113, 106340524, -64397478, 105660159, -64852084, 104857613,
						-65011720, 104055068, -64852084, 103374703, -64397478, 102920097, -63717113, 102760461, -62914568, 102920097, -62112022, 103374703,
						-61431657, 104055068, -60977052, 104857613, -60817416, 105660159, -60977052, 106340524, -61431657, 106795129, -62112022 })));

		ClipperOffset offseter = new ClipperOffset(2, 104857.61318750000);
		Paths64 solution = new Paths64();
		offseter.addPaths(subjects, JoinType.Round, EndType.Polygon);
		offseter.execute(-2212495.6382562499, solution);
		assertEquals(2, solution.size());
	}

	@Test
	void TestOffsets11() { // see #405
		PathsD subject = new PathsD();
		subject.add(Clipper.makePath(new double[] { -1.0, -1.0, -1.0, 11.0, 11.0, 11.0, 11.0, -1.0 }));
		// offset polygon
		PathsD solution = Clipper.inflatePaths(subject, -50, JoinType.Miter, EndType.Polygon);
		assertTrue(solution.isEmpty());
	}

	@Test
	void TestOffsets12() { // see #873
		Paths64 subject = new Paths64();
		subject.add(Clipper.makePath(new long[] { 667680768, -36382704, 737202688, -87034880, 742581888, -86055680, 747603968, -84684800 }));
		Paths64 solution = Clipper.inflatePaths(subject, -249561088, JoinType.Miter, EndType.Polygon);
		assertTrue(solution.isEmpty());
	}

	@Test
	void TestOffsets13() { // see #965
		Path64 subject1 = new Path64(Arrays.asList(new Point64(0, 0), new Point64(0, 10), new Point64(10, 0)));
		double delta = 2;

		Paths64 subjects1 = new Paths64();
		subjects1.add(subject1);
		Paths64 solution1 = Clipper.inflatePaths(subjects1, delta, JoinType.Miter, EndType.Polygon);
		long area1 = Math.round(Math.abs(Clipper.area(solution1)));
		assertEquals(122L, area1);

		Paths64 subjects2 = new Paths64();
		subjects2.add(subject1);
		// adding this single-point path must not change how the triangle is offset
		subjects2.add(new Path64(Arrays.asList(new Point64(0, 20))));
		Paths64 solution2 = Clipper.inflatePaths(subjects2, delta, JoinType.Miter, EndType.Polygon);
		long area2 = Math.round(Math.abs(Clipper.area(solution2)));
		assertEquals(122L + 16, area2); // the point becomes a separate 4x4 square
	}

	@Test
	void TestOffsetsJoinedTwoPointPathOrder() {
		// a 2-point joined path gets open path ends, which must not carry over to the
		// next path
		Path64 two = Clipper.makePath(new long[] { 0, 0, 100, 0 });
		Path64 tri = Clipper.makePath(new long[] { 0, 1000, 500, 1000, 500, 1500 });
		double triFirst = Clipper.area(Clipper.inflatePaths(new Paths64(tri, two), 20, JoinType.Miter, EndType.Joined));
		double twoFirst = Clipper.area(Clipper.inflatePaths(new Paths64(two, tri), 20, JoinType.Miter, EndType.Joined));
		assertEquals(73268.5, triFirst);
		assertEquals(triFirst, twoFirst);
	}

	@Test
	void TestOffsetsDegenerateGroupKeepsDeltaSign() {
		// a polygon group without a closed path must not change the delta of later
		// groups
		Path64 line = Clipper.makePath(new long[] { 0, 500, 100, 500 });
		Path64 square = Clipper.makePath(new long[] { 0, 0, 100, 0, 100, 100, 0, 100 });

		ClipperOffset lineOffset = new ClipperOffset();
		lineOffset.addPath(line, JoinType.Miter, EndType.Polygon);
		Paths64 lineSolution = new Paths64();
		lineOffset.execute(-10, lineSolution);

		ClipperOffset squareOffset = new ClipperOffset();
		squareOffset.addPath(square, JoinType.Miter, EndType.Polygon);
		Paths64 squareSolution = new Paths64();
		squareOffset.execute(-10, squareSolution);
		assertEquals(6400, Clipper.area(squareSolution));

		ClipperOffset bothOffset = new ClipperOffset();
		bothOffset.addPath(line, JoinType.Miter, EndType.Polygon);
		bothOffset.addPath(square, JoinType.Miter, EndType.Polygon);
		Paths64 bothSolution = new Paths64();
		bothOffset.execute(-10, bothSolution);
		assertEquals(Clipper.area(lineSolution) + Clipper.area(squareSolution), Clipper.area(bothSolution));
	}

	@Test
	void TestOffsetsDeltaCallbackRoundPointOrder() {
		// a single point must be rounded for its own delta, not the arc steps left by
		// an earlier path
		Path64 point = Clipper.makePath(new long[] { 0, 0 });
		Path64 line = Clipper.makePath(new long[] { 0, 1000, 100, 1000 });
		double[] areas = new double[2];

		for (int i = 0; i < 2; ++i) {
			ClipperOffset offset = new ClipperOffset();
			offset.addPaths(i == 0 ? new Paths64(point, line) : new Paths64(line, point), JoinType.Round, EndType.Joined);
			offset.setDeltaCallBack64((path, pathNorms, currPt, prevPt) -> 20.0);
			Paths64 solution = new Paths64();
			offset.execute(1.0, solution);
			areas[i] = Clipper.area(solution);
		}

		assertEquals(areas[1], areas[0]);
	}

	@Test
	void TestOffsetsSinglePointDeltaCallbackNormals() {
		ClipperOffset offset = new ClipperOffset();
		// the points come before and after a longer path so neither can see another
		// path's normals
		offset.addPaths(new Paths64(Clipper.makePath(new long[] { 0, 0 }), Clipper.makePath(new long[] { 100, 0, 200, 0, 200, 100 }),
				Clipper.makePath(new long[] { 500, 500 })), JoinType.Square, EndType.Polygon);

		boolean[] normalsMatchPath = { true };
		offset.setDeltaCallBack64((path, pathNorms, currPt, prevPt) -> {
			normalsMatchPath[0] = normalsMatchPath[0] && pathNorms.size() == path.size();
			return 10.0;
		});

		Paths64 solution = new Paths64();
		offset.execute(1.0, solution);
		assertTrue(normalsMatchPath[0]);
		assertEquals(3, solution.size());
	}

	@Test
	void TestOffsetsEmptyOpenPath() {
		Path64 line = Clipper.makePath(new long[] { 0, 0, 10, 0 });

		for (EndType et : new EndType[] { EndType.Joined, EndType.Butt, EndType.Square, EndType.Round }) {
			assertEquals(Clipper.inflatePaths(new Paths64(line), 10, JoinType.Square, et),
					Clipper.inflatePaths(new Paths64(new Path64(), line), 10, JoinType.Square, et), et.toString());
		}
	}

	@Test
	void TestOffsetsEmptyGroupOrientation() {
		// an empty group in front of a clockwise polygon must not empty the solution
		Path64 clockwiseSquare = Clipper.makePath(new long[] { 0, 0, 0, 100, 100, 100, 100, 0 });

		ClipperOffset offset = new ClipperOffset();
		offset.addPath(new Path64(), JoinType.Miter, EndType.Polygon);
		offset.addPath(clockwiseSquare, JoinType.Miter, EndType.Polygon);
		Paths64 solution = new Paths64();
		offset.execute(10, solution);
		assertEquals(14400, Clipper.area(solution));
	}

	@Test
	void TestOffsetsOpenPathBesideClockwisePolygon() {
		// every group's outers are wound positively, so an open path is kept beside a
		// clockwise polygon
		ClipperOffset offset = new ClipperOffset();
		offset.addPath(Clipper.makePath(new long[] { 0, 0, 0, 100, 100, 100, 100, 0 }), JoinType.Miter, EndType.Polygon);
		offset.addPath(Clipper.makePath(new long[] { 0, 500, 100, 500 }), JoinType.Miter, EndType.Butt);
		Paths64 solution = new Paths64();
		offset.execute(10, solution);
		assertEquals(120 * 120 + 100 * 20, Clipper.area(solution));
	}

	@Test
	void TestOffsetsReversedGroupSinglePoint() {
		// a clockwise group must offset its points exactly as a counter-clockwise group
		// does
		Path64 square = Clipper.makePath(new long[] { 0, 0, 100, 0, 100, 100, 0, 100 });
		Path64 clockwiseSquare = Clipper.makePath(new long[] { 0, 0, 0, 100, 100, 100, 100, 0 });
		Path64 point = Clipper.makePath(new long[] { 500, 500 });

		for (double delta : new double[] { 10, -10 }) {
			Paths64 expected = Clipper.inflatePaths(new Paths64(square, point), delta, JoinType.Miter, EndType.Polygon);
			Paths64 solution = Clipper.inflatePaths(new Paths64(clockwiseSquare, point), delta, JoinType.Miter, EndType.Polygon);
			assertEquals(expected.size(), solution.size());
			assertEquals(Clipper.area(expected), Clipper.area(solution));
		}
	}

	@Test
	void TestOffsetsDegeneratePathsFollowDeltaSign() {
		// points and lines have no area, so a positive delta grows them and a negative
		// one erodes them away
		Path64 point = Clipper.makePath(new long[] { 500, 500 });
		Path64 line = Clipper.makePath(new long[] { 500, 500, 600, 500 });
		Path64 square = Clipper.makePath(new long[] { 0, 0, 100, 0, 100, 100, 0, 100 });
		Path64 innerLine = Clipper.makePath(new long[] { 30, 50, 70, 50 });
		PathsD pointD = new PathsD();
		pointD.add(Clipper.makePath(new double[] { 5.0, 5.0 }));

		assertEquals(400, Clipper.area(Clipper.inflatePaths(new Paths64(point), 10, JoinType.Miter, EndType.Polygon)));
		assertEquals(2400, Clipper.area(Clipper.inflatePaths(new Paths64(line), 10, JoinType.Miter, EndType.Polygon)));
		assertTrue(Clipper.inflatePaths(new Paths64(point), -10, JoinType.Miter, EndType.Polygon).isEmpty());
		assertTrue(Clipper.inflatePaths(new Paths64(line), -10, JoinType.Miter, EndType.Polygon).isEmpty());
		assertTrue(Clipper.inflatePaths(pointD, -1, JoinType.Miter, EndType.Polygon, 2, 0, 2).isEmpty());

		// open paths are offset by their width, whatever the sign
		assertEquals(400, Clipper.area(Clipper.inflatePaths(new Paths64(point), -10, JoinType.Miter, EndType.Square)));
		assertEquals(2400, Clipper.area(Clipper.inflatePaths(new Paths64(line), -10, JoinType.Miter, EndType.Square)));

		// a bow-tie has no net area but is not flat, so it keeps growing as before
		Path64 bowTie = Clipper.makePath(new long[] { 0, 0, 100, 100, 0, 100, 100, 0 });
		assertEquals(5750, Clipper.area(Clipper.inflatePaths(new Paths64(bowTie), -10, JoinType.Miter, EndType.Polygon)));
		assertEquals(Clipper.area(Clipper.inflatePaths(new Paths64(square), -10, JoinType.Miter, EndType.Polygon)),
				Clipper.area(Clipper.inflatePaths(new Paths64(square, innerLine), -10, JoinType.Miter, EndType.Polygon)));

		// this hole's area rounds to zero in floating point, but it is not flat and
		// must survive
		Path64 outer = Clipper.makePath(new long[] { -100, 999999900, 10000101, 999999900, 10000101, 1010000100, -100, 1010000100 });
		Path64 hole = Clipper.makePath(new long[] { 10000001, 1010000000, 10000000, 1009999999, 0, 1000000000 });
		assertEquals(2, Clipper.inflatePaths(new Paths64(outer, hole), -10, JoinType.Miter, EndType.Polygon).size());
	}

	@Test
	void TestOffsetsDegeneratePathCallbackKeepsGrowth() {
		// the line grows at one end and erodes at the other, and its eroded end must
		// not cut into the square
		Path64 line = Clipper.makePath(new long[] { 0, 0, 100, 0 });
		Path64 square = Clipper.makePath(new long[] { -50, -50, 150, -50, 150, 50, -50, 50 });
		DeltaCallback64 deltaCb = (path, pathNorms, currPt, prevPt) -> {
			if (path.size() != 2) {
				return 0.0;
			}
			return currPt == 0 ? -20.0 : 10.0;
		};

		for (JoinType joinType : new JoinType[] { JoinType.Miter, JoinType.Square, JoinType.Bevel, JoinType.Round }) {
			ClipperOffset co = new ClipperOffset();
			co.addPaths(new Paths64(square, line), joinType, EndType.Polygon);
			Paths64 solution = new Paths64();
			co.execute(deltaCb, solution);
			assertEquals(Clipper.area(square), Clipper.area(solution), joinType.toString());

			// alone, the grown end survives
			co.clear();
			co.addPath(line, joinType, EndType.Polygon);
			co.execute(deltaCb, solution);
			assertTrue(Clipper.area(solution) > 0, joinType.toString());
		}
	}

	@Test
	void TestOffsetsInsignificantDeltaDropsOpenPaths() {
		// an open path offset by less than half a unit has no width, so it must not be
		// closed into a polygon
		Path64 openPath = Clipper.makePath(new long[] { 200, 0, 300, 0, 300, 100 });
		Path64 square = Clipper.makePath(new long[] { 0, 0, 100, 0, 100, 100, 0, 100 });
		PathsD openPathD = new PathsD();
		openPathD.add(Clipper.makePath(new double[] { 2, 0, 3, 0, 3, 1 }));

		for (EndType endType : new EndType[] { EndType.Joined, EndType.Butt, EndType.Square, EndType.Round }) {
			assertTrue(Clipper.inflatePaths(new Paths64(openPath), 0.3, JoinType.Miter, endType).isEmpty());
			assertTrue(Clipper.inflatePaths(new Paths64(openPath), 0, JoinType.Miter, endType).isEmpty());
			assertTrue(Clipper.inflatePaths(openPathD, 0, JoinType.Miter, endType, 2, 0, 2).isEmpty());

			ClipperOffset co = new ClipperOffset();
			co.addPath(square, JoinType.Miter, EndType.Polygon);
			co.addPath(openPath, JoinType.Miter, endType);
			Paths64 solution = new Paths64();
			co.execute(0.3, solution);
			assertEquals(Clipper.inflatePaths(new Paths64(square), 0.3, JoinType.Miter, EndType.Polygon), solution);
		}
	}

	@Test
	void TestOffsetsNonNegativeInputKeepsRegion() {
		// axis-aligned teeth and an integer delta make every crossing exact
		final long top = 300, bottom = 100, gap = 50;
		Path64 comb = Clipper.makePath(new long[] { 0, 0, 450, 0, 450, 300 });

		for (long x = 400; x >= 0; x -= 100) {
			comb.add(new Point64(x, top));
			comb.add(new Point64(x, bottom));
			comb.add(new Point64(x - gap, bottom));
			comb.add(new Point64(x - gap, top));
		}

		comb.remove(comb.size() - 1);
		comb.remove(comb.size() - 1);
		Path64 hole = Clipper.makePath(new long[] { 200, 15, 200, 85, 320, 85, 320, 55, 260, 55, 260, 15 });
		Paths64 combAndHole = new Paths64(comb, hole);

		assertTrue(Clipper.xor(offsetRound(combAndHole, 10, true), offsetRound(combAndHole, 10, false), FillRule.NonZero).isEmpty());

		// the bend's offset edges cross at (111.55, 123.1), unless arc steps beyond a
		// quarter turn disable the crossing
		Paths64 bend = new Paths64(Clipper.makePath(new long[] { 0, 0, 200, 0, 200, 100, 100, 100, 70, 140, 0, 140 }));
		Paths64 crossed = offsetRound(bend, 23.1, true);
		assertEquals(1, crossed.size());
		assertTrue(crossed.get(0).contains(new Point64(112, 123)));
		assertEquals(offsetRound(bend, 23.1, false, 23.1), offsetRound(bend, 23.1, true, 23.1));

		// each corner of the hole needs 11 units of its 15-unit edges, so two corners
		// can't share one
		Paths64 narrowHole = new Paths64(Clipper.makePath(new long[] { 0, 0, 100, 0, 100, 100, 0, 100 }),
				Clipper.makePath(new long[] { 40, 40, 40, 55, 55, 55, 55, 40 }));
		assertEquals(1, offsetRound(narrowHole, 10, true).size());

		// a join with an edge reaching where doubles are coarser than a unit keeps its
		// loop, as the sweep would round that edge onto a crossing 123 units away
		final long far = 3L << 58, side = 4096;
		Paths64 reachFar = new Paths64(Clipper.makePath(new long[] { side, 0, 0, 0, -far, far, -far - side, far, -far - side, -side, side, -side }));
		assertEquals(offsetRound(reachFar, 320, false), offsetRound(reachFar, 320, true));

		// a group of another join type keeps every group's concave loops
		Paths64[] withSquare = { new Paths64(), new Paths64() };
		for (int i = 0; i < 2; ++i) {
			ClipperOffset co = new ClipperOffset();
			co.setNonNegativeInput(i == 0);
			co.addPaths(bend, JoinType.Round, EndType.Polygon);
			co.addPath(Clipper.makePath(new long[] { 500, 0, 600, 0, 600, 100, 500, 100 }), JoinType.Square, EndType.Polygon);
			co.execute(23.1, withSquare[i]);
		}
		assertEquals(withSquare[1], withSquare[0]);

		// an edge too short to reach past its concave end, and a concave turn of more
		// than 90 degrees, keep their loops
		Paths64 shortEdge = new Paths64(Clipper.makePath(new long[] { 5230, 3140, 5270, 3120, 3880, 4160, 2000, 0 }));
		Paths64 sharpTurn = new Paths64(Clipper.makePath(new long[] { 297, 198, 269, 147, 287, 186, 250, 108 }));
		assertEquals(offsetRound(shortEdge, 474.5, false), offsetRound(shortEdge, 474.5, true));
		assertEquals(offsetRound(sharpTurn, 10, false), offsetRound(sharpTurn, 10, true));
	}

	@Test
	void TestOffsetsNearReversedConcaveJoins() {
		// shrinking a needle far past its width must leave nothing, whatever its tip
		// joins add
		Paths64 needle = new Paths64(Clipper.makePath(new long[] { 0, 0, 100, 0, 50, 1 }));
		assertTrue(Clipper.inflatePaths(needle, -10000, JoinType.Bevel, EndType.Polygon).isEmpty());
		assertTrue(Clipper.inflatePaths(needle, -10000, JoinType.Miter, EndType.Polygon, 200, 0).isEmpty());
		assertTrue(Clipper.inflatePaths(needle, -10000, JoinType.Round, EndType.Polygon, 2, 10000).isEmpty());

		// growing an outer far past the width of its needle-shaped hole must close the
		// hole
		Paths64 needleHole = new Paths64(Clipper.makePath(new long[] { -50000, -50000, 50000, -50000, 50000, 50000, -50000, 50000 }),
				Clipper.makePath(new long[] { 0, -1000, 0, -999, 25, -1000 }));
		assertEquals(1, Clipper.inflatePaths(needleHole, 10000, JoinType.Bevel, EndType.Polygon).size());

		// an exact reversal is not concave, so it keeps its round cap
		Paths64 flat = Clipper.inflatePaths(new Paths64(Clipper.makePath(new long[] { 6, 8, 9, 12, 0, 0 })), 10, JoinType.Round, EndType.Polygon);
		assertEquals(1, flat.size());
		assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(new Point64(12, 16), flat.get(0)));
	}

	@Test
	void TestOffsetsShrinkingNearlyFlatJoins() {
		// a circle of radius 25000 with 111 vertices, so each offset tip lies within a
		// unit of the other offset line
		Path64 circle = new Path64();

		for (int i = 0; i < 111; ++i) {
			final double a = 2 * Math.PI * i / 111;
			circle.add(new Point64(Math.round(156176 + 25000 * Math.cos(a)), Math.round(149930 + 25000 * Math.sin(a))));
		}

		// rounding left a 1-unit edge beside some corners
		for (double delta : new double[] { -50, -364 }) {
			Paths64 solution = Clipper.inflatePaths(new Paths64(circle), delta, JoinType.Miter, EndType.Polygon, 1.2, 0);
			assertEquals(1, solution.size());
			Path64 ring = solution.get(0);
			assertEquals(circle.size(), ring.size());

			for (int j = 0, k = ring.size() - 1; j < ring.size(); k = j++) {
				assertTrue(Clipper.distanceSqr(ring.get(k), ring.get(j)) >= 100);
			}
		}
	}

	@Test
	void TestOffsetsArcStepsOutOfRange() {
		// so tight an arc tolerance on so large a delta needs more arc steps than an
		// int holds
		Paths64 square = new Paths64(Clipper.makePath(new long[] { 0, 0, 1000, 0, 1000, 1000, 0, 1000 }));
		Paths64 point = new Paths64(Clipper.makePath(new long[] { 0, 0 }));

		for (Paths64 paths : Arrays.asList(square, point)) {
			ClipperOffset co = new ClipperOffset(2.0, 0x1p-26);
			co.addPaths(paths, JoinType.Round, EndType.Polygon);
			Paths64 solution = new Paths64();
			co.execute(0x1p33, solution);
			assertEquals(ClipperOffset.RANGE_ERROR, co.getErrorCode());
			assertTrue(solution.isEmpty());
		}
	}

	@Test
	void TestOffsetsSquarePointBeyondInt() {
		// a point's square can be wider than an int
		Paths64 solution = Clipper.inflatePaths(new Paths64(Clipper.makePath(new long[] { 0, 0 })), 0x1p33, JoinType.Square, EndType.Polygon);
		assertEquals(1, solution.size());
		assertEquals(0x1p68, Clipper.area(solution.get(0)), 4 * Math.ulp(0x1p68));
	}

	@Test
	void TestOffsetsDeltaOutOfRange() {
		Paths64 square = new Paths64(Clipper.makePath(new long[] { 0, 0, 1000, 0, 1000, 1000, 0, 1000 }));
		Paths64 line = new Paths64(Clipper.makePath(new long[] { 0, 0, 1000, 0 }));
		Paths64 point = new Paths64(Clipper.makePath(new long[] { 0, 0 }));

		// every delta entry point must report the same range error
		for (double delta : new double[] { 0x1p61, -0x1p61, Double.POSITIVE_INFINITY, Double.NaN }) {
			DeltaCallback64 always = (path, pathNorms, currPt, prevPt) -> delta;
			DeltaCallback64 start = (path, pathNorms, currPt, prevPt) -> currPt != 0 ? 10.0 : delta;
			DeltaCallback64 end = (path, pathNorms, currPt, prevPt) -> currPt != 0 ? delta : 10.0;
			assertDeltaRangeError(square, EndType.Polygon, null, delta);
			assertDeltaRangeError(square, EndType.Polygon, always, delta);
			assertDeltaRangeError(line, EndType.Butt, start, delta);
			assertDeltaRangeError(line, EndType.Butt, end, delta);
			assertDeltaRangeError(point, EndType.Polygon, always, delta);
		}

		// a delta in range with a large miter limit can still carry points past a long,
		// or past MAX_COORD on either side
		long[][] triangles = { { 0, -1, 8, 0, 0, 1 }, { -12, 0, 12, 0, 0, 5 }, { 0, -1, 2, 0, 0, 1 } };
		double[] miterLimits = { 9, 6, 3 };

		for (int i = 0; i < triangles.length; ++i) {
			ClipperOffset co = new ClipperOffset(miterLimits[i]);
			co.addPaths(new Paths64(Clipper.makePath(triangles[i])), JoinType.Miter, EndType.Polygon);
			Paths64 solution = new Paths64();
			co.execute(0x1p60, solution);
			assertEquals(ClipperOffset.RANGE_ERROR, co.getErrorCode());
			assertTrue(solution.isEmpty());
		}
	}

	@Test
	void TestOffsetsDeltaCallbackStopsAfterError() {
		// a group is dropped once a delta fails, so neither the rest of its path, its
		// end cap nor its other paths ask again
		Paths64 paths = new Paths64(Clipper.makePath(new long[] { 0, 0, 1000, 0, 1000, 1000 }), Clipper.makePath(new long[] { 2000, 0 }));
		int[] calls = { 0 };
		ClipperOffset co = new ClipperOffset();
		co.addPaths(paths, JoinType.Miter, EndType.Butt);
		Paths64 solution = new Paths64();
		co.execute((path, pathNorms, currPt, prevPt) -> {
			++calls[0];
			return currPt == 1 ? Double.NaN : 10.0;
		}, solution);
		assertEquals(ClipperOffset.RANGE_ERROR, co.getErrorCode());
		assertTrue(solution.isEmpty());
		assertEquals(2, calls[0]);
	}

	@Test
	void TestOffsetsClampToRange() {
		Paths64 square = new Paths64(Clipper.makePath(new long[] { 0, 0, 1000, 0, 1000, 1000, 0, 1000 }));
		Paths64 origin = new Paths64(Clipper.makePath(new long[] { 0, 0 }));
		final long maxDelta = InternalClipper.MAX_COORD64 - 255; // the largest double below 2^61

		// so tight an arc tolerance on so large a delta takes 2^20 steps per circle,
		// not more than an int holds
		for (Paths64 paths : Arrays.asList(square, origin)) {
			Paths64 solution = offsetClamped(paths, JoinType.Round, 0x1p33, 2.0, 0x1p-26, null, 0);
			double expected = Math.abs(Clipper.area(paths)) + 4 * 1000 * 0x1p33 * (paths.get(0).size() > 1 ? 1 : 0) + Math.PI * 0x1p66;
			assertEquals(1, solution.size());
			assertTrue(solution.get(0).size() <= (1 << 20) + 8);
			assertEquals(1.0, Clipper.area(solution) / expected, 1e-9);
		}

		// a delta from MAX_COORD up keeps its sign at the largest valid magnitude, and
		// the points past MAX_COORD saturate
		for (double delta : new double[] { 0x1p62, Double.POSITIVE_INFINITY }) {
			assertMaxDeltaBounds(maxDelta, offsetClamped(square, JoinType.Miter, delta, 0));
			assertMaxDeltaBounds(maxDelta, offsetClamped(square, JoinType.Miter, 0, 2.0, 0, (path, pathNorms, currPt, prevPt) -> delta, 0));
			assertTrue(offsetClamped(square, JoinType.Miter, -delta, 0).isEmpty());
		}

		// a flat path grown by a callback keeps only what grew, and what grew past
		// MAX_COORD saturates first
		Paths64 line = new Paths64(Clipper.makePath(new long[] { InternalClipper.MAX_COORD64 - 1536, 0, InternalClipper.MAX_COORD64 - 512, 0 }));
		Paths64 grown = offsetClamped(line, JoinType.Round, 0, 2.0, 0, (path, pathNorms, currPt, prevPt) -> 1024.0, 0);
		assertFalse(grown.isEmpty());
		assertEquals(InternalClipper.MAX_COORD64, Clipper.getBounds(grown).right);

		// a NaN delta has no magnitude to clamp
		assertTrue(offsetClamped(square, JoinType.Miter, Double.NaN, ClipperOffset.RANGE_ERROR).isEmpty());

		// miters past a long and past MAX_COORD saturate on whichever side they leave
		long[][] triangles = { { 0, -1, 8, 0, 0, 1 }, { -12, 0, 12, 0, 0, 5 }, { 0, -1, 2, 0, 0, 1 } };
		double[] miterLimits = { 9, 6, 3 };
		boolean[] left = { false, true, false };

		for (int i = 0; i < triangles.length; ++i) {
			Rect64 bounds = Clipper
					.getBounds(offsetClamped(new Paths64(Clipper.makePath(triangles[i])), JoinType.Miter, 0x1p60, miterLimits[i], 0, null, 0));
			assertEquals(InternalClipper.MAX_COORD64, bounds.right);
			assertEquals(left[i], bounds.left == InternalClipper.MIN_COORD64);
		}

		// a circle that fits beside MAX_COORD keeps its shape, though its centre
		// doesn't fit a double
		Paths64 atOrigin = offsetClamped(origin, JoinType.Round, 16, 0);
		Paths64 besideLimit = new Paths64(Clipper.makePath(new long[] { InternalClipper.MAX_COORD64 - 32, 0 }));
		assertEquals(Clipper.translatePaths(atOrigin, InternalClipper.MAX_COORD64 - 32, 0), offsetClamped(besideLimit, JoinType.Round, 16, 0));

		// a coordinate that needn't saturate is ellipse()'s, so -100 + 10.5 and -100 +
		// the next double both round to -90
		for (double radius : new double[] { 10.5, Math.nextUp(10.5) }) {
			Paths64 atTop = new Paths64(Clipper.makePath(new long[] { -100, InternalClipper.MAX_COORD64 }));
			assertEquals(-90, Clipper.getBounds(offsetClamped(atTop, JoinType.Round, radius, 0)).right);
		}

		// a point's circle saturates too, and ellipse()'s own step count for a coarse
		// arc tolerance takes the same cap
		Paths64 point = new Paths64(Clipper.makePath(new long[] { 1000, 0 }));
		assertEquals(InternalClipper.MAX_COORD64, Clipper.getBounds(offsetClamped(point, JoinType.Round, 0x1p62, 0)).right);
		Paths64 circle = offsetClamped(origin, JoinType.Round, 0x1p60, 2.0, 0x1p60, null, 0);
		assertEquals(1, circle.size());
		assertTrue(circle.get(0).size() <= 1 << 20);
		assertEquals(1.0, Clipper.area(circle) / (Math.PI * 0x1p120), 1e-9);
	}

	@Test
	void TestOffsetsInputOutOfRange() {
		// clamping saturates input beyond MAX_COORD to the limit, so this is the result
		// to expect from it
		Paths64 limit = new Paths64(Clipper.makePath(new long[] { InternalClipper.MAX_COORD64, 0 }));
		Paths64 expected = offsetClamped(limit, JoinType.Round, 16, 0);
		assertFalse(expected.isEmpty());

		ClipperOffset co = new ClipperOffset();
		co.addPaths(new Paths64(Clipper.makePath(new long[] { InternalClipper.MAX_COORD64 + 1000, 0 })), JoinType.Round, EndType.Polygon);
		Paths64 solution = new Paths64();

		// input beyond MAX_COORD fails, even a point that a negative delta leaves out
		co.execute(-16, solution);
		assertTrue(solution.isEmpty());
		assertEquals(ClipperOffset.RANGE_ERROR, co.getErrorCode());

		// execute() decides, so clamping set after addPaths() applies, and clearing it
		// fails again
		co.setClampToRange(true);
		co.execute(16, solution);
		assertEquals(expected, solution);
		assertEquals(0, co.getErrorCode());
		co.setClampToRange(false);
		co.execute(16, solution);
		assertTrue(solution.isEmpty());
		assertEquals(ClipperOffset.RANGE_ERROR, co.getErrorCode());
	}

	@Test
	void TestOffsetsEllipseStepsOutOfRange() {
		// at half a unit of accuracy, a circle of radius 2^60 needs 3.4e9 steps
		assertTrue(Clipper.ellipse(new Point64(0, 0), 0x1p60).isEmpty());
		assertTrue(Clipper.ellipse(new PointD(0, 0), Double.POSITIVE_INFINITY, 0, 4).isEmpty());

		// an integral ellipse's points must fit its type and the coordinate range, and
		// a tiny one must not divide by zero
		assertTrue(Clipper.ellipse(new Point64(1023, 0), 0x1.fffffffffffffp62, 1.0, 4).isEmpty());
		assertTrue(Clipper.ellipse(new Point64(0, 0), 0x1p61, 1.0, 4).isEmpty());
		assertEquals(4, Clipper.ellipse(new Point64(0, 0), 0x1p61 - 256, 1.0, 4).size());
		assertTrue(Clipper.ellipse(new Point64(0, 0), 1.0, 0x1p61, 4).isEmpty());
		assertEquals(1, Clipper.ellipse(new PointD(0, 0), 0.0625).size());

		// an arc tolerance as coarse as the delta leaves a point's circle to ellipse(),
		// and the offset reports its failure
		ClipperOffset co = new ClipperOffset(2.0, 0x1p60);
		co.addPaths(new Paths64(Clipper.makePath(new long[] { 0, 0 })), JoinType.Round, EndType.Polygon);
		Paths64 solution = new Paths64();
		co.execute(0x1p60, solution);
		assertEquals(ClipperOffset.RANGE_ERROR, co.getErrorCode());
		assertTrue(solution.isEmpty());
	}

	private static Paths64 offsetRound(Paths64 paths, double delta, boolean nonNegativeInput) {
		return offsetRound(paths, delta, nonNegativeInput, 0);
	}

	private static Paths64 offsetRound(Paths64 paths, double delta, boolean nonNegativeInput, double arcTolerance) {
		ClipperOffset co = new ClipperOffset(2.0, arcTolerance);
		co.setNonNegativeInput(nonNegativeInput);
		co.addPaths(paths, JoinType.Round, EndType.Polygon);
		Paths64 solution = new Paths64();
		co.execute(delta, solution);
		return solution;
	}

	private static void assertDeltaRangeError(Paths64 paths, EndType endType, DeltaCallback64 callback, double delta) {
		ClipperOffset co = new ClipperOffset();
		co.addPaths(paths, JoinType.Miter, endType);
		Paths64 solution = new Paths64();
		if (callback != null) {
			co.execute(callback, solution);
		} else {
			co.execute(delta, solution);
		}
		assertEquals(ClipperOffset.RANGE_ERROR, co.getErrorCode());
		assertTrue(solution.isEmpty());
	}

	private static Paths64 offsetClamped(Paths64 paths, JoinType joinType, double delta, int expectedError) {
		return offsetClamped(paths, joinType, delta, 2.0, 0, null, expectedError);
	}

	private static Paths64 offsetClamped(Paths64 paths, JoinType joinType, double delta, double miterLimit, double arcTolerance, DeltaCallback64 callback,
			int expectedError) {
		ClipperOffset co = new ClipperOffset(miterLimit, arcTolerance);
		assertFalse(co.getClampToRange());
		co.setClampToRange(true);
		co.addPaths(paths, joinType, EndType.Polygon);
		Paths64 solution = new Paths64();
		if (callback != null) {
			co.execute(callback, solution);
		} else {
			co.execute(delta, solution);
		}
		assertEquals(expectedError, co.getErrorCode());
		return solution;
	}

	private static void assertMaxDeltaBounds(long maxDelta, Paths64 solution) {
		Rect64 bounds = Clipper.getBounds(solution);
		assertEquals(-maxDelta, bounds.left);
		assertEquals(-maxDelta, bounds.top);
		assertEquals(InternalClipper.MAX_COORD64, bounds.right);
		assertEquals(InternalClipper.MAX_COORD64, bounds.bottom);
	}

	private static Point64 midPoint(Point64 p1, Point64 p2) {
		Point64 result = new Point64();
		result.setX((p1.x + p2.x) / 2);
		result.setY((p1.y + p2.y) / 2);
		return result;
	}

	private static double distance(Point64 pt1, Point64 pt2) {
		long dx = pt1.x - pt2.x;
		long dy = pt1.y - pt2.y;
		return Math.sqrt(dx * dx + dy * dy);
	}

	static class OffsetQual {
		PointD smallestInSub;
		PointD smallestInSol;
		PointD largestInSub;
		PointD largestInSol;
	}

	private static OffsetQual getOffsetQuality(Path64 subject, Path64 solution, double delta) {
		if (subject.size() == 0 || solution.size() == 0)
			return new OffsetQual();

		double desiredDistSqr = delta * delta;
		double smallestSqr = desiredDistSqr;
		double largestSqr = desiredDistSqr;
		OffsetQual oq = new OffsetQual();

		final int subVertexCount = 4; // 1 .. 100 :)
		final double subVertexFrac = 1.0 / subVertexCount;
		Point64 solPrev = solution.get(solution.size() - 1);

		for (Point64 solPt0 : solution) {
			for (int i = 0; i < subVertexCount; ++i) {
				// divide each edge in solution into series of sub-vertices (solPt)
				PointD solPt = new PointD(solPrev.x + (solPt0.x - solPrev.x) * subVertexFrac * i, solPrev.y + (solPt0.y - solPrev.y) * subVertexFrac * i);

				// now find the closest point in subject to each of these solPt
				PointD closestToSolPt = new PointD(0, 0);
				double closestDistSqr = Double.POSITIVE_INFINITY;
				Point64 subPrev = subject.get(subject.size() - 1);

				for (Point64 subPt : subject) {
					PointD closestPt = getClosestPointOnSegment(solPt, subPt, subPrev);
					subPrev = subPt;
					double sqrDist = distanceSqr(closestPt, solPt);
					if (sqrDist < closestDistSqr) {
						closestDistSqr = sqrDist;
						closestToSolPt = closestPt;
					}
				}

				// see how this distance compares with every other solPt
				if (closestDistSqr < smallestSqr) {
					smallestSqr = closestDistSqr;
					oq.smallestInSub = closestToSolPt;
					oq.smallestInSol = solPt;
				}
				if (closestDistSqr > largestSqr) {
					largestSqr = closestDistSqr;
					oq.largestInSub = closestToSolPt;
					oq.largestInSol = solPt;
				}
			}
			solPrev = solPt0;
		}
		return oq;
	}

	private static PointD getClosestPointOnSegment(PointD offPt, Point64 seg1, Point64 seg2) {
		// Handle case where segment is actually a point
		if (seg1.x == seg2.x && seg1.y == seg2.y) {
			return new PointD(seg1.x, seg1.y);
		}

		double dx = seg2.x - seg1.x;
		double dy = seg2.y - seg1.y;

		double q = ((offPt.x - seg1.x) * dx + (offPt.y - seg1.y) * dy) / (dx * dx + dy * dy);

		// Clamp q between 0 and 1
		q = Math.max(0, Math.min(1, q));

		return new PointD(seg1.x + q * dx, seg1.y + q * dy);
	}
	private static double distanceSqr(PointD pt1, PointD pt2) {
		double dx = pt1.x - pt2.x;
		double dy = pt1.y - pt2.y;
		return dx * dx + dy * dy;
	}

	private static double distance(PointD pt1, PointD pt2) {
		return Math.sqrt(distanceSqr(pt1, pt2));
	}

}
