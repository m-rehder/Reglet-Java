package com.maganati.reglet.imaging;

/** Builds a glyph outline from relative moves, as charstrings draw; each moveto closes the figure before. */
final class OutlineBuilder {
    private double x;
    private double y;
    private double offsetX;
    private double offsetY;
    private boolean open;
    private int points;

    RasterPath path = new RasterPath();

    double x() {
        return x;
    }

    double y() {
        return y;
    }

    /** The same path, drawn from another origin (the parts of an accented character). */
    OutlineBuilder nested(double x, double y) {
        return new OutlineBuilder(this.path, x, y);
    }

    OutlineBuilder() {}

    private OutlineBuilder(RasterPath path, double x, double y) {
        this.path = path;
        offsetX = x;
        offsetY = y;
    }

    void setPoint(double x, double y) {
        this.x = x;
        this.y = y;
    }

    void moveBy(double dx, double dy) {
        finish();
        this.x += dx;
        this.y += dy;
        count(1);
        this.path.moveTo(this.x + offsetX, this.y + offsetY);
        this.open = true;
    }

    void lineBy(double dx, double dy) {
        begin();
        this.x += dx;
        this.y += dy;
        count(1);
        this.path.lineTo(this.x + offsetX, this.y + offsetY);
    }

    void curveBy(double dx1, double dy1, double dx2, double dy2, double dx3, double dy3) {
        begin();
        var x1 = this.x + dx1;
        var y1 = this.y + dy1;
        var x2 = x1 + dx2;
        var y2 = y1 + dy2;
        this.x = x2 + dx3;
        this.y = y2 + dy3;
        count(3);
        this.path.curveTo(x1 + offsetX, y1 + offsetY, x2 + offsetX, y2 + offsetY, this.x + offsetX, this.y + offsetY);
    }

    void finish() {
        if (this.open) {
            this.path.close();
            this.open = false;
        }
    }

    // A charstring may draw before its first moveto; it starts at the current point.
    private void begin() {
        if (!this.open) {
            this.path.moveTo(this.x + offsetX, this.y + offsetY);
            this.open = true;
        }
    }

    private void count(int points) {
        this.points += points;
        if (this.points > FontProgram.MAX_GLYPH_POINTS) {
            throw new FontDamageException();
        }
    }
}
