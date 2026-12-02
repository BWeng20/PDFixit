package com.bw.pdfixit.template.model;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;

class CropTest {

    @Test
    void test_of() {
        Assertions.assertEquals(new Crop(10, 25, 50, 0), Crop.of(new Rectangle(20, 20, 80, 60), 200, 80));
        // What is outside the picture is ignored.
        Assertions.assertEquals(new Crop(50, 0, 0, 0), Crop.of(new Rectangle(100, -10, 500, 500), 200, 80));
        Assertions.assertNull(Crop.of(new Rectangle(0, 0, 200, 80), 200, 80));
        Assertions.assertNull(Crop.of(new Rectangle(-5, -5, 300, 300), 200, 80));
        Assertions.assertNull(Crop.of(new Rectangle(300, 0, 50, 50), 200, 80));
    }

    /**
     * Also a tiny area at any place gives a crop that can be read again.
     */
    @Test
    void test_tinyAreaIsValid() {
        for (double x = 0; x < 300; x += 7.3)
            for (double size : new double[]{0.001, 0.5, 2}) {
                Crop crop = Crop.of(new Rectangle2D.Double(x, x, size, size), 300, 301);
                Assertions.assertTrue(crop.isValid(), crop.toString());
                Rectangle r = crop.area(300, 301);
                Assertions.assertTrue(new Rectangle(300, 301).contains(r), crop + " " + r);
            }
        Assertions.assertTrue(Crop.of(new Rectangle2D.Double(299.999, 0, 0.001, 5), 300, 301).isValid());
    }

    @Test
    void test_area() {
        Assertions.assertEquals(new Rectangle(20, 20, 80, 60), new Crop(10, 25, 50, 0).area(200, 80));
        // At least one pixel.
        Assertions.assertEquals(new Rectangle(0, 0, 1, 1), new Crop(0, 0, 99, 99).area(3, 3));
        Assertions.assertEquals(new Rectangle(2, 2, 1, 1), new Crop(99, 99, 0, 0).area(3, 3));
    }
}
