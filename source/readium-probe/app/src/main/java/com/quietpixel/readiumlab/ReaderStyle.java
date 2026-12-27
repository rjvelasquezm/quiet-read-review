package com.quietpixel.readiumlab;

/** Local appearance preferences; no telemetry or mutation of original EPUB. */
public record ReaderStyle(Face face, Paper paper, int sizePercent, boolean authorLayout,
                          Margin margin, Leading leading, boolean scroll, Alignment alignment,
                          Paragraph paragraph, boolean hyphens, int brightnessPercent, Weight weight) {
    public enum Face { LITERATA, GARAMOND, ATKINSON, PUBLISHER }
    public enum Paper {
        PAPER(0xfffaf4e8,0xff121212,0xff5d574e,0xffdbd2c0,0xffbfc5b5),
        WHITE(0xffffffff,0xff121212,0xff585858,0xffe2e2e2,0xffc2c4c0),
        NIGHT(0xff000000,0xfffefefe,0xffbdbdbd,0xff353535,0xff535854);
        public final int back,ink,muted,rule,highlight;
        Paper(int back,int ink,int muted,int rule,int highlight){
            this.back=back;this.ink=ink;this.muted=muted;this.rule=rule;this.highlight=highlight;
        }
    }
    public enum Margin {
        NARROW("Narrow",0.75), NORMAL("Normal",1.15), WIDE("Wide",1.65);
        public final String label;public final double value;
        Margin(String label,double value){this.label=label;this.value=value;}
    }
    public enum Leading {
        COMPACT("Compact",1.4), NORMAL("Normal",1.65), RELAXED("Relaxed",1.9);
        public final String label;public final double value;
        Leading(String label,double value){this.label=label;this.value=value;}
    }
    public enum Alignment {
        START("Left / start"), JUSTIFY("Justified");
        public final String label;Alignment(String label){this.label=label;}
    }
    public enum Paragraph {
        PUBLISHER("Publisher",null), COMPACT("Compact",0.35), NORMAL("Normal",0.75), RELAXED("Relaxed",1.2);
        public final String label;public final Double value;
        Paragraph(String label,Double value){this.label=label;this.value=value;}
    }
    public enum Weight {
        PUBLISHER("Publisher",null), LIGHTER("Lighter",0.75), NORMAL("Normal",1.0), MEDIUM("Medium",1.25), HEAVIER("Heavier",1.5);
        public final String label;public final Double value;
        Weight(String label,Double value){this.label=label;this.value=value;}
    }
    public ReaderStyle(Face face,Paper paper,int sizePercent,boolean authorLayout,Margin margin,Leading leading,
                       boolean scroll,Alignment alignment,Paragraph paragraph,boolean hyphens,int brightnessPercent){
        this(face,paper,sizePercent,authorLayout,margin,leading,scroll,alignment,paragraph,hyphens,brightnessPercent,Weight.PUBLISHER);
    }
    public ReaderStyle(Face face,Paper paper,int sizePercent,boolean authorLayout){
        this(face,paper,sizePercent,authorLayout,Margin.NORMAL,Leading.NORMAL,false,Alignment.START,Paragraph.PUBLISHER,false,0);
    }
    public ReaderStyle {
        if(face==null)face=Face.LITERATA;
        if(paper==null)paper=Paper.PAPER;
        if(margin==null)margin=Margin.NORMAL;
        if(leading==null)leading=Leading.NORMAL;
        if(alignment==null)alignment=Alignment.START;
        if(paragraph==null)paragraph=Paragraph.PUBLISHER;
        if(weight==null)weight=Weight.PUBLISHER;
        sizePercent=Math.max(90,Math.min(220,sizePercent));
        if(brightnessPercent!=0)brightnessPercent=Math.max(15,Math.min(100,brightnessPercent));
    }
    public static ReaderStyle defaults(float platformScale){
        float s=Float.isFinite(platformScale)?platformScale:1f;
        return new ReaderStyle(Face.LITERATA,Paper.PAPER,Math.round(115*s),true);
    }
    private static <E extends Enum<E>> E parse(Class<E> type,String value,E fallback){
        try{return Enum.valueOf(type,value);}catch(Exception e){return fallback;}
    }
    public static ReaderStyle restore(String face,String paper,int size,boolean authorLayout){
        return restore(face,paper,size,authorLayout,null,null,false,null,null,false,0);
    }
    public static ReaderStyle restore(String face,String paper,int size,boolean authorLayout,String margin,String leading,
                                      boolean scroll,String alignment,String paragraph,boolean hyphens,int brightness){
        return restore(face,paper,size,authorLayout,margin,leading,scroll,alignment,paragraph,hyphens,brightness,null);
    }
    public static ReaderStyle restore(String face,String paper,int size,boolean authorLayout,String margin,String leading,
                                      boolean scroll,String alignment,String paragraph,boolean hyphens,int brightness,String weight){
        return new ReaderStyle(parse(Face.class,face,Face.LITERATA),parse(Paper.class,paper,Paper.PAPER),size,authorLayout,
            parse(Margin.class,margin,Margin.NORMAL),parse(Leading.class,leading,Leading.NORMAL),scroll,
            parse(Alignment.class,alignment,Alignment.START),parse(Paragraph.class,paragraph,Paragraph.PUBLISHER),hyphens,brightness,parse(Weight.class,weight,Weight.PUBLISHER));
    }
    public ReaderStyle withFace(Face next){return new ReaderStyle(next,paper,sizePercent,authorLayout,margin,leading,scroll,alignment,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withPaper(Paper next){return new ReaderStyle(face,next,sizePercent,authorLayout,margin,leading,scroll,alignment,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withSize(int next){return new ReaderStyle(face,paper,next,authorLayout,margin,leading,scroll,alignment,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withAuthorLayout(boolean next){return new ReaderStyle(face,paper,sizePercent,next,margin,leading,scroll,alignment,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withMargin(Margin next){return new ReaderStyle(face,paper,sizePercent,authorLayout,next,leading,scroll,alignment,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withLeading(Leading next){return new ReaderStyle(face,paper,sizePercent,false,margin,next,scroll,alignment,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withScroll(boolean next){return new ReaderStyle(face,paper,sizePercent,authorLayout,margin,leading,next,alignment,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withAlignment(Alignment next){return new ReaderStyle(face,paper,sizePercent,false,margin,leading,scroll,next,paragraph,hyphens,brightnessPercent,weight);}
    public ReaderStyle withParagraph(Paragraph next){return new ReaderStyle(face,paper,sizePercent,false,margin,leading,scroll,alignment,next,hyphens,brightnessPercent,weight);}
    public ReaderStyle withHyphens(boolean next){return new ReaderStyle(face,paper,sizePercent,false,margin,leading,scroll,alignment,paragraph,next,brightnessPercent,weight);}
    public ReaderStyle withBrightness(int next){return new ReaderStyle(face,paper,sizePercent,authorLayout,margin,leading,scroll,alignment,paragraph,hyphens,next,weight);}
    public ReaderStyle withWeight(Weight next){return new ReaderStyle(face,paper,sizePercent,next==Weight.PUBLISHER&&authorLayout,margin,leading,scroll,alignment,paragraph,hyphens,brightnessPercent,next);}
    /** Calibrate visible lowercase size from measured glyph x height at weight 400.
     * Literata opsz18 x-height 0.508em, Garamond 0.405em, Atkinson 0.496em.
     * Initial visual hypothesis, not a claim of faster reading. */
    public double effectiveScale(){
        double factor=switch(face){case GARAMOND->.508/.405;case ATKINSON->.508/.496;default->1.0;};
        return Math.min(2.4,sizePercent/100d*factor);
    }
    private static double linear(int v){double a=v/255d;return a<=.04045?a/12.92:Math.pow((a+.055)/1.055,2.4);}
    private static double luminance(int color){return .2126*linear((color>>16)&255)+.7152*linear((color>>8)&255)+.0722*linear(color&255);}
    public static double contrast(int a,int b){double x=luminance(a),y=luminance(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);}
}
