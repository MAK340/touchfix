import com.mk.touchfix.TouchDecoder;
import java.util.*;
public class DecoderTest {
  static List<String> out = new ArrayList<>();
  static TouchDecoder d = new TouchDecoder((a,i,n,ids,xs,ys,m)->{
    StringBuilder sb=new StringBuilder(a+"@"+i+":");
    for(int k=0;k<n;k++) sb.append(" ").append(ids[k]).append("(").append(xs[k]).append(",").append(ys[k]).append(")");
    out.add(sb.toString());});
  static void abs(int c,int v){d.feed(3,c,v);} static void syn(){d.feed(0,0,0);}
  static void check(String name, String... exp){ if(!out.equals(Arrays.asList(exp))){System.out.println("FAIL "+name+" got "+out);System.exit(1);} System.out.println("ok "+name); out.clear();}
  public static void main(String[] a){
    // single tap, like recorded goodix data (no ABS_MT_SLOT)
    abs(0x39,0x8b0);abs(0x35,404);abs(0x36,594);abs(0x30,83);d.feed(1,0x14a,1);syn();
    abs(0x39,-1);d.feed(1,0x14a,0);syn();
    check("tap","0@0: 0(404,594)","1@0: 0(404,594)");
    // drag
    abs(0x39,1);abs(0x35,100);abs(0x36,100);syn(); abs(0x35,110);syn(); abs(0x36,130);syn(); abs(0x39,-1);syn();
    check("drag","0@0: 0(100,100)","2@0: 0(110,100)","2@0: 0(110,130)","1@0: 0(110,130)");
    // two fingers
    abs(0x2f,0);abs(0x39,5);abs(0x35,10);abs(0x36,10);syn();
    abs(0x2f,1);abs(0x39,6);abs(0x35,50);abs(0x36,60);syn();
    abs(0x2f,0);abs(0x39,-1);syn();
    abs(0x2f,1);abs(0x39,-1);syn();
    check("multi","0@0: 0(10,10)","5@1: 0(10,10) 1(50,60)","6@0: 0(10,10) 1(50,60)","1@0: 1(50,60)");
    // dropped events cancel
    abs(0x2f,0);abs(0x39,7);abs(0x35,1);abs(0x36,1);syn(); d.feed(0,3,0); abs(0x35,9); syn(); abs(0x39,8);abs(0x35,2);abs(0x36,2);syn();
    check("dropped","0@0: 0(1,1)","3@0: 0(1,1)","0@0: 0(2,2)");
    System.out.println("ALL PASS");
  }
}
