package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 D (GeoJSON) and E1 (frame times, COCO), plus B1's allowlist mapping. */
class RoadDataTest {
    @Suppress("UNCHECKED_CAST")
    private fun obj(v: Any?) = v as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    private fun list(v: Any?) = v as List<Any?>

    @Test fun geojsonParsesWithOnlyTheFields() {
        val pts = listOf(
            RoadData.Point("pothole", 6.927149, 79.861244, 1_766_480_400_000, 1_766_480_461_999, 3),
            RoadData.Point("flood", -6.000004, 179.999996, null, null, null),
            RoadData.Point("clip", 7.0, 80.0, 1_766_480_400_000, 1_766_480_400_000, 1),
            RoadData.Point("home", 7.0, 80.0, 0, 0, 1), // not an exportable type
            RoadData.Point("bump", Double.NaN, 80.0, 0, 0, 1), // no place
        )
        val root = obj(TestJson.parse(RoadData.geojson(pts)))
        assertEquals(listOf("type", "features"), root.keys.toList())
        assertEquals("FeatureCollection", root["type"])
        val fs = list(root["features"]).map { obj(it) }
        assertEquals(3, fs.size)
        for (f in fs) {
            assertEquals(listOf("type", "geometry", "properties"), f.keys.toList())
            assertEquals("Feature", f["type"])
            val g = obj(f["geometry"])
            assertEquals(listOf("type", "coordinates"), g.keys.toList())
            assertEquals("Point", g["type"])
            assertEquals(2, list(g["coordinates"]).size)
            assertEquals(listOf("type", "first_seen", "last_seen", "hits"), obj(f["properties"]).keys.toList())
        }
        // [lon, lat], 5 decimals, rounded.
        val c0 = list(obj(fs[0]["geometry"])["coordinates"]).map { (it as Num).text }
        assertEquals(listOf("79.86124", "6.92715"), c0)
        val c1 = list(obj(fs[1]["geometry"])["coordinates"]).map { (it as Num).text }
        assertEquals(listOf("180.00000", "-6.00000"), c1)
        val p0 = obj(fs[0]["properties"])
        assertEquals("pothole", p0["type"])
        assertEquals("2025-12-23T09:00:00Z", p0["first_seen"])
        assertEquals("2025-12-23T09:01:01Z", p0["last_seen"]) // to the second, never rounded up
        assertEquals("3", (p0["hits"] as Num).text)
        val p1 = obj(fs[1]["properties"])
        assertNull(p1["first_seen"]); assertNull(p1["hits"]) // a flood spot keeps no times or count
        assertEquals("{\"type\":\"FeatureCollection\",\"features\":[]}", RoadData.geojson(emptyList()))
    }

    @Test fun frameTimesOnePerSecond() {
        assertEquals(45, Frames.times(45_000_000).size)
        assertEquals(46, Frames.times(45_500_000).size)
        assertEquals(listOf(0L, 1_000_000L, 2_000_000L), Frames.times(2_000_001))
        assertEquals(1, Frames.times(1).size)
        assertTrue(Frames.times(0).isEmpty())
    }

    @Test fun cocoShape() {
        val n = Frames.times(3_200_000).size
        val root = obj(TestJson.parse(Frames.coco(n, 1280, 720)))
        assertEquals(listOf("images", "annotations", "categories"), root.keys.toList())
        val imgs = list(root["images"]).map { obj(it) }
        assertEquals(4, imgs.size)
        assertEquals(listOf("id", "file_name", "width", "height"), imgs[0].keys.toList())
        assertEquals(listOf("1", "2", "3", "4"), imgs.map { (it["id"] as Num).text })
        assertEquals(listOf("00001.jpg", "00002.jpg", "00003.jpg", "00004.jpg"), imgs.map { it["file_name"] })
        assertEquals("1280", (imgs[0]["width"] as Num).text)
        assertEquals("720", (imgs[0]["height"] as Num).text)
        assertTrue(list(root["annotations"]).isEmpty())
        val cat = obj(list(root["categories"]).single())
        assertEquals(listOf("id", "name", "supercategory"), cat.keys.toList())
        assertEquals(0, list(obj(TestJson.parse(Frames.coco(0, 1280, 720)))["images"]).size)
    }

    @Test fun animalLabelsMapToKinds() {
        assertEquals(listOf("dog", "cow", "elephant"), Animals.LABELS)
        assertEquals("dog", Animals.k("dog"))
        assertEquals("cow", Animals.k("cow"))
        assertEquals("elephant", Animals.k("elephant"))
        assertNull(Animals.k("horse"))
        assertNull(Animals.k("car")) // vehicles stay with Live's own table
    }
}
