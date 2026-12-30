package com.flipyear.upscale;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.zip.CRC32;

/** Reusable upright relative regions. No file identity, pixels or inference settings. */
public final class SelectionPreset {
    private final Selection[] boxes;
    private static final String VERSION="FY1";
    public SelectionPreset(Selection... areas) {
        if (areas.length>Selection.LIMIT) throw new IllegalArgumentException("Too many regions");
        boxes=areas.clone();
        for (Selection box:boxes) Objects.requireNonNull(box);
    }
    public Selection[] selections(){return boxes.clone();}
    public int size(){return boxes.length;}
    public Upscaler.Options applyTo(Upscaler.Options base){return base.withSelections(boxes);}

    private static String check(String body){
        CRC32 crc=new CRC32();
        crc.update(body.getBytes(StandardCharsets.US_ASCII));
        return Long.toHexString(crc.getValue());
    }
    /** Compact versioned text with a checksum for accidental corruption. */
    public String encode(){
        StringBuilder out=new StringBuilder(VERSION);
        for(Selection box:boxes){
            out.append('|').append(box.left).append(',').append(box.top).append(',')
               .append(box.right).append(',').append(box.bottom).append(',')
               .append(box.protect?'P':'E').append(',').append(box.feather);
        }
        String body=out.toString();
        return body+"#"+check(body);
    }
    /** Reject invalid records instead of silently enhancing the entire photo. */
    public static SelectionPreset decode(String text){
        if(text==null||text.length()>1024)throw new IllegalArgumentException("Bad preset length");
        int i=text.lastIndexOf('#');
        if(i<3||!check(text.substring(0,i)).equals(text.substring(i+1)))
            throw new IllegalArgumentException("Bad preset checksum");
        String[] rows=text.substring(0,i).split("[|]",-1);
        if(!VERSION.equals(rows[0])||rows.length>Selection.LIMIT+1)
            throw new IllegalArgumentException("Unsupported preset");
        Selection[] items=new Selection[rows.length-1];
        for(int n=1;n<rows.length;n++){
            String[] f=rows[n].split(",",-1);
            if(f.length!=6||!("P".equals(f[4])||"E".equals(f[4])))
                throw new IllegalArgumentException("Invalid region");
            items[n-1]=new Selection(Float.parseFloat(f[0]),Float.parseFloat(f[1]),
                Float.parseFloat(f[2]),Float.parseFloat(f[3]),"P".equals(f[4]),Integer.parseInt(f[5]));
        }
        return new SelectionPreset(items);
    }
}
