import java.io.*;
import java.util.*;
/**
 * Copies, equality and removals through views of subclasses that override nothing or little.
 */
public class SubclassCopies {
 static class Log extends OutputStream{
    public void write(int b){System.out.print("i");}
    public void write(byte[] b,int o,int n){System.out.print("b"+n);}
    public void flush(){System.out.print("f");}
 }
 static class PS extends PrintStream{ PS(){super(new Log(),true);} }
 static class AL extends ArrayList<Integer>{}
 static class LL extends LinkedList<Integer>{}
 static class DH extends LinkedHashMap<Integer,Integer>{}
 public static void main(String[] args){
   for(PrintStream ps:List.of(new PrintStream(new Log(),true),new PS())){
      ps.println("abc");ps.format("%d",3);ps.flush();System.out.println();
   }
   LL l=new LL();l.add(1);LL lc=(LL)l.clone();lc.addFirst(2);System.out.println(l+" "+lc);
   for(int n:new int[]{0,1,2,16,64}){
     AL a=new AL();for(int i=0;i<n;i++)a.add(i);
     ArrayList<Integer> b=new ArrayList<>(a);
     System.out.println(a.equals(b)+" "+b.equals(a));
     for(Set<Integer> s:List.<Set<Integer>>of(new HashSet<>(),new LinkedHashSet<>(),new TreeSet<>())){
       s.addAll(a);s.removeAll(s);System.out.print(s.size()+" ");
     }
     System.out.println();
     DH m=new DH();for(int i=0;i<n;i++)m.putFirst(i,i%2==0?null:i);
     while(!m.isEmpty()){
        System.out.print(m.sequencedValues().reversed().removeFirst()+" ");
        if(!m.isEmpty())System.out.print(m.sequencedEntrySet().removeFirst()+" ");
        if(!m.isEmpty())System.out.print(m.sequencedKeySet().removeLast()+" ");
     }
     System.out.println();
   }
 }
}
