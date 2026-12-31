package dev.folio.reader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import android.content.Context;
import org.json.*;

final class Note {
    static final String EXT=".folio-note";
    enum Style { Text, Heading, Subheading, Task, Bullet, Number, Quote, Code, Divider }
    static final class Block {
        Style style;
        String text;
        boolean checked;
        Block(Style style,String text,boolean checked){
            this.style=style;this.text=text;this.checked=checked;
        }
    }
    String title="";
    final List<Block> blocks=new ArrayList<>();
    Note(){blocks.add(new Block(Style.Text,"",false));}
    String name(){return title.trim().isEmpty()?"Untitled":title.trim();}
    String base(){return name().replaceAll("[^\\p{L}\\p{N} _.-]","_").replaceFirst("^\\.+","_").replaceFirst("^(.{60}).+$","$1");}
    byte[] encode()throws Exception{
        JSONArray rows=new JSONArray();
        for(Block b:blocks)rows.put(new JSONArray().put(b.style.name()).put(b.text).put(b.checked));
        byte[] data=new JSONObject().put("version",1).put("title",title).put("blocks",rows).toString().getBytes(StandardCharsets.UTF_8);
        if(data.length>VaultStore.LIMIT)throw new IOException("Note too large");
        return data;
    }
    static Note decode(byte[] bytes)throws Exception{
        JSONObject json=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
        if(json.getInt("version")!=1)throw new IOException("Unsupported note version");
        Note n=new Note();
        n.title=json.getString("title");
        JSONArray rows=json.getJSONArray("blocks");
        if(rows.length()>1000)throw new IOException("Too many blocks");
        n.blocks.clear();
        for(int i=0;i<rows.length();i++){
            JSONArray row=rows.getJSONArray(i);
            n.blocks.add(new Block(Style.valueOf(row.getString(0)),row.getString(1),row.getBoolean(2)));
        }
        return n;
    }
    String markdown(){
        StringBuilder out=new StringBuilder("# ").append(name()).append("\n\n");
        int number=0;
        for(Block b:blocks){
            number=b.style==Style.Number?number+1:0;
            out.append(switch(b.style){
                case Heading -> "## "+b.text;
                case Subheading -> "### "+b.text;
                case Task -> (b.checked?"- [x] ":"- [ ] ")+b.text;
                case Bullet -> "- "+b.text;
                case Number -> number+". "+b.text;
                case Quote -> "> "+b.text.replace("\n","\n> ");
                case Code -> "```\n"+b.text+"\n```";
                case Divider -> "---";
                default -> b.text;
            }).append("\n\n");
        }
        return out.toString();
    }
    static File dir(Context c){return new File(c.getNoBackupFilesDir(),"notes");}
    static File file(Context c,String id){return new File(dir(c),UUID.fromString(id).toString());}
    static Note read(File f)throws Exception{return decode(Files.readAllBytes(f.toPath()));}
    void write(File f)throws Exception{
        Files.createDirectories(f.getParentFile().toPath());
        Path tmp=Files.createTempFile(f.getParentFile().toPath(),"draft",".tmp");
        try{
            Files.write(tmp,encode());
            Files.move(tmp,f.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
}
