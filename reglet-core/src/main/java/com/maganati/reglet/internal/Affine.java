package com.maganati.reglet.internal;

/** x' = a·x + c·y + e, y' = b·x + d·y + f. Internal API. */
public record Affine(double a, double b, double c, double d, double e, double f) {
    public static final Affine IDENTITY = new Affine(1, 0, 0, 1, 0, 0);

    public double x(double x, double y) {
        return a * x + c * y + e;
    }

    public double y(double x, double y) {
        return b * x + d * y + f;
    }

    /** This after {@code first}: first is applied to a point, then this. */
    public Affine after(Affine first) {
        return new Affine(a * first.a + c * first.b, b * first.a + d * first.b, a * first.c + c * first.d, b * first.c + d * first.d,
            a * first.e + c * first.f + e, b * first.e + d * first.f + f);
    }

    public double determinant() {
        return a * d - b * c;
    }
}
