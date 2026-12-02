package net.methanium.veiled.client.screen.widgets;

/** Source rectangle for a tile cropped after clockwise quarter-turn rotation. */
public record TileCrop(int x, int y, int width, int height) {
    public static TileCrop rotated(int size, int width, int height, int turns) {
        if(size<=0 || width<0 || width>size || height<0 || height>size || turns<0 || turns>3)
            throw new IllegalArgumentException("Invalid tile crop");
        int x=switch(turns){case 2 -> size-width;case 3 -> size-height;default -> 0;};
        int y=switch(turns){case 1 -> size-width;case 2 -> size-height;default -> 0;};
        return new TileCrop(x,y,turns%2==0?width:height,turns%2==0?height:width);
    }
}
