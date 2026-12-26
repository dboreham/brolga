import java.util.*;
import java.util.stream.*;
// 20,000 random pipelines of gathers, other stages and terminals, traced. gather_matrix.py compares
// the trace of a compiled build with the JVM's.
public class GatherMatrix {
 static StringBuilder log=new StringBuilder();
 static Gatherer<Integer,?,Integer> g(int k,boolean stop) {
 return Gatherer.ofSequential(()->{log.append("I"+k);return new int[1];},
 (s,x,d)->{log.append("T"+k+x);boolean more=d.push(x);return more&&(!stop||++s[0]<2);},
 (s,d)->{log.append("F"+k+d.isRejecting()); d.push(7);});
 }
 static Stream<Integer> stage(Stream<Integer> s,int c,int k){
 return switch(c){
 case 0->s.gather(g(k,true));case 1->s.gather(g(k,false));
 case 2->s.limit(0);case 3->s.limit(2);case 4->s.takeWhile(x->x!=2);
 case 5->s.flatMap(x->Stream.of(x,x));case 6->s.sorted();case 7->s.skip(1);
 case 8->s.<Integer>mapMulti((x,d)->{d.accept(x);d.accept(x+1);});
 case 9->Stream.concat(s,Stream.of(4));case 10->s.mapToInt(x->x).boxed();
 case 11->s.gather(Gatherers.<Integer>windowFixed(2)).map(w->w.stream().reduce(0,Integer::sum));
 case 12->s.gather(Gatherers.scan(()->0,Integer::sum));
 case 13->s.filter(x->false); case 14->s.unordered();case 15->s.onClose(()->log.append("C"));
 case 16->s.gather(Gatherers.fold(()->0,Integer::sum));
 default->s.map(x->x);};
 }
 static Object end(Stream<Integer> s,int t){
 List<Integer> l=new ArrayList<>();
 switch(t){
 case 0:s.iterator().forEachRemaining(l::add);return l;
 case 1:var p=s.spliterator();p.tryAdvance(l::add);p.forEachRemaining(l::add);return l;
 case 2:return s.findFirst();case 3:return s.anyMatch(x->x>1);
 case 4:return s.count();default:return s.toList();}
 }
 public static void main(String[] args){
 Random r=new Random(470);
 for(int i=0;i<20000;i++){
 int t=i%6;
 Stream<Integer> s=Stream.of(3,1,2).peek(x->log.append("S"+x));
 String desc=""+t;
 for(int k=0;k<5;k++){int c=k==2?r.nextInt(2):r.nextInt(18);desc+="."+c;s=stage(s,c,k);}
 Object o=end(s,t);s.close();System.out.println(desc+" "+o+" |"+log);log.setLength(0);
 }
 for(int i=0;i<6;i++) System.out.println(end(Stream.of(1).flatMap(x->Stream.iterate(1,y->{if(y>10)throw new Error();return y+1;})).gather(g(1,true)),i));
 }
}
