import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
/**
 * Lists and maps changed through their own views, and keys whose hashCode or equals place or throw.
 * An ArrayDeque added to itself is left out, which is undefined, and so is a long list rotated by
 * Integer.MIN_VALUE: ours follows the documented formula and the JVM does not.
 */
public class ViewsOfItself {
 static class Key {
   LinkedHashMap<Object,Integer> map; int mode;
   Key(LinkedHashMap<Object,Integer> m,int i){map=m;mode=i;}
   public int hashCode(){if(mode==1)throw new IllegalStateException(); if(mode==2){mode=0;map.putLast("x",2);}return 1;}
   public boolean equals(Object x){if(mode==3)throw new IllegalStateException();if(mode==4){mode=0;map.putLast("x",2);}return this==x;}
   public String toString(){return "k";}
 }
 public static void main(String[] args){
   for(int i=1;i<=4;i++){
     LinkedHashMap<Object,Integer> map=new LinkedHashMap<>();map.put(1,1);map.put(null,0);
     try{map.putFirst(new Key(map,i),5);}catch(IllegalStateException e){}
     map.put("after",6);System.out.println(map);
   }
   for(int n:new int[]{0,1,2,15,16,17,64,100}){
     ArrayDeque<Integer> d;
     d=new ArrayDeque<>(Collections.emptyList());for(int i=0;i<n;i++){d.addFirst(i);d.addLast(-i);}
     d.addAll(d.reversed()); System.out.println("rev "+d.size()+" "+Arrays.hashCode(d.toArray()));
     for(List<Integer> l:List.<List<Integer>>of(new ArrayList<>(n),new LinkedList<>(),new Vector<>(n),new Stack<>())){
       for(int i=0;i<n;i++)l.add(i%4==0?null:i);
       List<Integer> v=l.subList(n/2,n).reversed();
       v.addAll(v);v.removeIf(Objects::isNull);Collections.rotate(l,Integer.MAX_VALUE);
       System.out.println(l.hashCode());
     }
     for(Map<Integer,Integer> a:List.<Map<Integer,Integer>>of(new TreeMap<>(),new HashMap<>(),new LinkedHashMap<>(),new Hashtable<>(),new ConcurrentHashMap<>())){
       for(int i=0;i<n;i++)a.put(i,i);
       a.replaceAll((k,v)->v+1);a.values().remove(2);a.keySet().remove(3);a.entrySet().remove(Map.entry(0,1));
       System.out.print(a.size()+" "+a.hashCode()+" ");a.keySet().removeAll(a.keySet());System.out.println(a.size());
     }
   }
 }
}
