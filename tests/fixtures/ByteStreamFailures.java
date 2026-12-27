import java.io.*;
import java.util.*;
/**
 * Short reads, a read of 0, failures part way through and the print methods a subclass sees.
 */
public class ByteStreamFailures {
 static class In extends InputStream {
   int p,calls,fail;
   public int read(){throw new AssertionError();}
   public int read(byte[] b,int o,int n)throws IOException{
     calls++;if(calls==fail)throw new IOException();
     if(n==0||calls==2)return 0;
     if(p>=33000)return -1;
     int k=Math.min(n,Math.min(33000-p,713));
     for(int i=0;i<k;i++)b[o+i]=(byte)p++;
     return k;
   }
 }
 static class P extends PrintStream {
   P(OutputStream o){super(o,true);}
   public void write(byte[] b,int off,int n){System.out.print("w"+n);super.write(b,off,n);}
   public void flush(){System.out.print("f");super.flush();}
   public void print(String s){System.out.print("p");super.print(s);}
   public PrintStream format(Locale l,String f,Object... a){System.out.print("L");return super.format(l,f,a);}
 }
 static class W extends PrintWriter {
   W(Writer o){super(o,true);}
   public void write(String s,int off,int n){System.out.print("w"+n);super.write(s,off,n);}
   public void flush(){System.out.print("f");super.flush();}
   public void print(String s){System.out.print("p");super.print(s);}
   public PrintWriter format(Locale l,String f,Object... a){System.out.print("L");return super.format(l,f,a);}
 }
 public static void main(String[] args)throws Exception {
   for(int i=0;i<5;i++)for(int fail:new int[]{0,4,26}){
     In in=new In();in.fail=fail;ByteArrayOutputStream b=new ByteArrayOutputStream();
     try{switch(i){
       case 0:b.write(in.readNBytes(32769));break;
       case 1:b.write(in.readAllBytes());break;
       case 2:in.transferTo(b);break;
       case 3:System.out.print(in.skip(32000)+" ");break;
       case 4:byte[] arr=new byte[34000];b.write(arr,0,in.readNBytes(arr,0,34000));
     }}catch(IOException e){System.out.print("io ");}
     System.out.println(in.p+" "+in.calls+" "+Arrays.hashCode(b.toByteArray()));
   }
   ByteArrayOutputStream b=new ByteArrayOutputStream();P p=new P(b);
   p.format("%s%d","hi",3);p.printf("%s","x");p.println("z");p.flush();System.out.print(b.toString());
   StringWriter s=new StringWriter();W w=new W(s);
   w.format("%s%d","hi",3);w.printf("%s","x");w.println("z");w.flush();System.out.print(s.toString());
 }
}
