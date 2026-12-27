package com.quietpixel.readiumlab;
public final class NanoNotePolicyChecks {
    private static int checks;
    private static void check(boolean b){if(!b)throw new AssertionError("check "+(checks+1));checks++;}
    public static void main(String[] args){
        String source="The evening turned cold. She put on a coat and walked home.";
        String output="Evidence: The evening turned cold.\nNote: The passage suggests that the temperature influenced her actions.";
        var note=NanoNotePolicy.parse(source,output,true,false);
        check(note!=null);check(note.evidence().equals("The evening turned cold."));
        check(note.interpretation().contains("temperature"));
        check(NanoNotePolicy.parse(source,output,false,false)==null);
        check(NanoNotePolicy.parse(source,output,true,true)==null);
        check(NanoNotePolicy.parse(source,"Evidence: invented words\nNote: Something else happens.",true,false)==null);
        check(NanoNotePolicy.parse(source,output+"\nAnother line",true,false)==null);
        check(NanoNotePolicy.parse(source,output.replace("temperature","https://example.com"),true,false)==null);
        check(NanoNotePolicy.parse(source,"Evidence: The evening turned cold.\nNote: x",true,false)==null);
        check(NanoNotePolicy.parse(source,"Evidence: The evening turned cold.\nNote: "+"a".repeat(501),true,false)==null);
        check(NanoNotePolicy.parse(source,"Evidence: The evening turned cold.\nNote: Inferred\u202E text.",true,false)==null);
        check(NanoNotePolicy.parse(source,output.replace("Note: ",""),true,false)==null);
        check(NanoNotePolicy.parse(null,output,true,false)==null);
        check(!NanoNotePolicy.validSource("a".repeat(2501)));check(!NanoNotePolicy.validSource("short"));check(!NanoNotePolicy.validSource("x\u0000y xxxxx"));
        check(NanoNotePolicy.validSource("a".repeat(2500)));check(NanoNotePolicy.validSource("long source\nquote"));
        check(NanoNotePolicy.fits(3808,4000));check(!NanoNotePolicy.fits(3809,4000));check(!NanoNotePolicy.fits(-1,4000));check(!NanoNotePolicy.fits(Integer.MAX_VALUE,Integer.MAX_VALUE));
        check(NanoNotePolicy.parse("La noche estaba fría. Ella se puso un abrigo.","Evidence: La noche estaba fría.\nNote: El frío explica la elección del abrigo.",true,false)!=null);
        check(NanoNotePolicy.parse(source,output.replace("\n","\r\n"),true,false)!=null);
        System.out.println("NanoNotePolicy: "+checks+" checks passed; simulated output, no AI inference");
    }
}
