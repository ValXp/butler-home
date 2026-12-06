package dev.butlerhome.launcher;
import java.util.Arrays;
/** Host-side checks for the exact cached blur kernel used on Android. */
public final class BoxBlurTest {
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    public static void main(String[] args){
        int[] uniform=new int[31*17];Arrays.fill(uniform,0xff4280c0);BoxBlur.blur(uniform,31,17,12);for(int pixel:uniform)check(pixel==0xff4280c0,"Constant color/edge changed");
        int[] single={0x80f01080};BoxBlur.blur(single,1,1,20);check(single[0]==0x80f01080,"Single pixel alpha changed");
        int[] impulse=new int[41*41];Arrays.fill(impulse,0xff000000);impulse[20*41+20]=0xffffffff;BoxBlur.blur(impulse,41,41,2);check((impulse[20*41+20]&255)>0,"Impulse lost");for(int x=0;x<20;x++)check(impulse[20*41+x]==impulse[20*41+40-x],"Asymmetric blur");
        int[] checker=new int[512*1109];for(int i=0;i<checker.length;i++)checker[i]=(i%512)%16<8?0xffffffff:0xff000000;long start=System.nanoTime();BoxBlur.blur(checker,512,1109,14);int min=255,max=0;for(int y=100;y<1000;y++)for(int x=100;x<400;x++){int value=checker[y*512+x]&255;min=Math.min(min,value);max=Math.max(max,value);check((checker[y*512+x]>>>24)==255,"Alpha changed");}check(max-min<8,"Periodic texture was not smoothed");System.out.println("PASS constant/edge, single-pixel alpha, impulse symmetry, periodic contrast="+(max-min)+"/255;512x1109 cached preparation ms="+(System.nanoTime()-start)/1000000);
    }
}
