package com.wathiq.pdfstudio.feature.organizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScannerLogicTest {

    private val rect = ScanQuad(
        ScanPoint(10.0, 10.0), ScanPoint(110.0, 10.0),
        ScanPoint(110.0, 160.0), ScanPoint(10.0, 160.0)
    )

    // ---------------- orderCorners ----------------

    @Test fun ordersShuffledCorners() {
        val shuffled = listOf(
            ScanPoint(110.0, 160.0), ScanPoint(10.0, 10.0),
            ScanPoint(10.0, 160.0), ScanPoint(110.0, 10.0)
        )
        assertEquals(rect, orderCorners(shuffled))
    }

    @Test fun ordersTiltedQuad() {
        val tilted = listOf(
            ScanPoint(150.0, 30.0), ScanPoint(60.0, 50.0),
            ScanPoint(90.0, 210.0), ScanPoint(190.0, 180.0)
        )
        val quad = orderCorners(tilted)
        assertNotNull(quad)
        assertEquals(ScanPoint(60.0, 50.0), quad!!.topLeft)
        assertEquals(ScanPoint(150.0, 30.0), quad.topRight)
        assertEquals(ScanPoint(190.0, 180.0), quad.bottomRight)
        assertEquals(ScanPoint(90.0, 210.0), quad.bottomLeft)
    }

    @Test fun rejectsWrongCountDuplicatesAndCollinear() {
        assertNull(orderCorners(listOf(ScanPoint(0.0, 0.0), ScanPoint(1.0, 0.0), ScanPoint(1.0, 1.0))))
        assertNull(
            orderCorners(
                listOf(
                    ScanPoint(0.0, 0.0), ScanPoint(0.0, 0.0),
                    ScanPoint(10.0, 0.0), ScanPoint(10.0, 10.0)
                )
            )
        )
        // Three collinear points cannot form a convex quad.
        assertNull(
            orderCorners(
                listOf(
                    ScanPoint(0.0, 0.0), ScanPoint(50.0, 0.0),
                    ScanPoint(100.0, 0.0), ScanPoint(50.0, 50.0)
                )
            )
        )
        assertNull(
            orderCorners(
                listOf(
                    ScanPoint(Double.NaN, 0.0), ScanPoint(10.0, 0.0),
                    ScanPoint(10.0, 10.0), ScanPoint(0.0, 10.0)
                )
            )
        )
    }

    // ---------------- quad geometry ----------------

    @Test fun areaCentroidSidesAspect() {
        assertEquals(100.0 * 150.0, rect.area, 1e-9)
        assertEquals(ScanPoint(60.0, 85.0), rect.centroid)
        assertEquals(listOf(100.0, 150.0, 100.0, 150.0), rect.sideLengths)
        assertEquals(500.0, rect.perimeter, 1e-9)
        assertEquals(1.5, rect.aspectRatio, 1e-9)
        assertTrue(rect.isConvex)
        rect.interiorAnglesDeg.forEach { assertEquals(90.0, it, 1e-9) }
    }

    @Test fun concaveQuadIsNotConvex() {
        val dented = ScanQuad(
            ScanPoint(0.0, 0.0), ScanPoint(100.0, 0.0),
            ScanPoint(50.0, 40.0), ScanPoint(0.0, 100.0)
        )
        assertFalse(dented.isConvex)
        assertEquals(0.0, scoreQuad(dented, 200.0, 200.0, edgeSupport = 1.0), 0.0)
    }

    @Test fun normalisedRoundTrip() {
        val normalised = rect.normalised(200.0, 200.0)
        assertEquals(ScanPoint(0.05, 0.05), normalised.topLeft)
        val back = normalised.denormalised(200.0, 200.0)
        back.corners.zip(rect.corners).forEach { (a, b) ->
            assertEquals(b.x, a.x, 1e-9)
            assertEquals(b.y, a.y, 1e-9)
        }
    }

    @Test fun fullFrameFallbackQuad() {
        val frame = ScanQuad.fullFrame(400.0, 300.0, marginFraction = 0.05)
        assertEquals(ScanPoint(20.0, 15.0), frame.topLeft)
        assertEquals(ScanPoint(380.0, 285.0), frame.bottomRight)
        assertTrue(frame.isConvex)
    }

    @Test fun pointInPolygonBasics() {
        assertTrue(pointInPolygon(ScanPoint(60.0, 85.0), rect.corners))
        assertFalse(pointInPolygon(ScanPoint(5.0, 85.0), rect.corners))
        assertFalse(pointInPolygon(ScanPoint(60.0, 200.0), rect.corners))
    }

    // ---------------- scoring ----------------

    @Test fun goodQuadScoresHighBadQuadsLow() {
        // A4-ish page covering half of a 400x300 frame, strong edges.
        val page = ScanQuad(
            ScanPoint(90.0, 30.0), ScanPoint(290.0, 45.0),
            ScanPoint(300.0, 270.0), ScanPoint(80.0, 255.0)
        )
        val good = scoreQuad(page, 400.0, 300.0, edgeSupport = 0.95)
        assertTrue("good quad scored $good", good > 0.85)

        // Same quad, no gradient along its edges: must drop a lot.
        val noEdges = scoreQuad(page, 400.0, 300.0, edgeSupport = 0.0)
        assertTrue(noEdges < good - 0.3)

        // A speck.
        val speck = ScanQuad(
            ScanPoint(10.0, 10.0), ScanPoint(30.0, 10.0),
            ScanPoint(30.0, 40.0), ScanPoint(10.0, 40.0)
        )
        assertTrue(scoreQuad(speck, 400.0, 300.0, edgeSupport = 1.0) < 0.65)

        // A long strip (aspect 10).
        val strip = ScanQuad(
            ScanPoint(10.0, 130.0), ScanPoint(390.0, 130.0),
            ScanPoint(390.0, 168.0), ScanPoint(10.0, 168.0)
        )
        assertTrue(scoreQuad(strip, 400.0, 300.0, edgeSupport = 1.0) < good)

        // The whole frame is the background, not a document.
        val whole = ScanQuad.fullFrame(400.0, 300.0, marginFraction = 0.0)
        assertTrue(scoreQuad(whole, 400.0, 300.0, edgeSupport = 1.0) < 0.75)
    }

    // ---------------- homography ----------------

    @Test fun identityHomography() {
        val p = ScanPoint(37.0, 91.0)
        val mapped = Homography.IDENTITY.map(p)
        assertEquals(p.x, mapped.x, 1e-9)
        assertEquals(p.y, mapped.y, 1e-9)
    }

    @Test fun quadToRectMapsCornersExactly() {
        val quad = ScanQuad(
            ScanPoint(60.0, 50.0), ScanPoint(260.0, 30.0),
            ScanPoint(290.0, 330.0), ScanPoint(40.0, 310.0)
        )
        val homography = quadToRectHomography(quad, 200, 300)
        assertNotNull(homography)
        val expected = listOf(
            ScanPoint(0.0, 0.0), ScanPoint(200.0, 0.0),
            ScanPoint(200.0, 300.0), ScanPoint(0.0, 300.0)
        )
        quad.corners.zip(expected).forEach { (corner, target) ->
            val mapped = homography!!.map(corner)
            assertEquals(target.x, mapped.x, 1e-6)
            assertEquals(target.y, mapped.y, 1e-6)
        }
        // Centre of the quad maps near the centre of the rectangle
        // (exactly only for a parallelogram; perspective shifts it a bit).
        val centre = homography!!.map(quad.centroid)
        assertTrue(abs(centre.x - 100.0) < 25.0)
        assertTrue(abs(centre.y - 150.0) < 40.0)
    }

    @Test fun homographyInverseRoundTrip() {
        val source = listOf(
            ScanPoint(60.0, 50.0), ScanPoint(260.0, 30.0),
            ScanPoint(290.0, 330.0), ScanPoint(40.0, 310.0)
        )
        val destination = listOf(
            ScanPoint(0.0, 0.0), ScanPoint(200.0, 0.0),
            ScanPoint(200.0, 300.0), ScanPoint(0.0, 300.0)
        )
        val forward = computeHomography(source, destination)!!
        val inverse = forward.inverse()!!
        val probe = ScanPoint(150.0, 180.0)
        val roundTrip = inverse.map(forward.map(probe))
        assertEquals(probe.x, roundTrip.x, 1e-6)
        assertEquals(probe.y, roundTrip.y, 1e-6)
    }

    @Test fun degenerateHomographyReturnsNull() {
        val collinear = listOf(
            ScanPoint(0.0, 0.0), ScanPoint(50.0, 0.0),
            ScanPoint(100.0, 0.0), ScanPoint(50.0, 50.0)
        )
        val rectPoints = rect.corners
        assertNull(computeHomography(collinear, rectPoints))
        assertNull(computeHomography(rectPoints.drop(1), rectPoints))
        assertNull(quadToRectHomography(rect, 0, 100))
    }

    @Test fun warpOutputSizeUsesLongerEdges() {
        val quad = ScanQuad(
            ScanPoint(0.0, 0.0), ScanPoint(100.0, 0.0),
            ScanPoint(120.0, 200.0), ScanPoint(0.0, 180.0)
        )
        val (w, h) = warpOutputSize(quad)
        // Bottom edge sqrt(120^2+20^2)=121.7 beats the 100 top edge;
        // right edge sqrt(20^2+200^2)=201.0 beats the 180 left edge.
        assertEquals(122, w)
        assertEquals(201, h)
    }
}
