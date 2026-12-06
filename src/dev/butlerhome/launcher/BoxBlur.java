package dev.butlerhome.launcher;
/** Linear-time separable blur, prepared once per supplied backdrop, never during a draw. */
final class BoxBlur {
    static void blur(int[] pixels,int width,int height,int radius){
        if(radius<1)return;int[] scratch=new int[pixels.length];
        for(int pass=0;pass<3;pass++){axis(pixels,scratch,width,height,radius,true);axis(scratch,pixels,width,height,radius,false);}
    }
    private static void axis(int[] input,int[] output,int width,int height,int radius,boolean horizontal){
        int lines=horizontal?height:width,length=horizontal?width:height,step=horizontal?1:width,count=radius*2+1;
        for(int line=0;line<lines;line++){int base=horizontal?line*width:line;long a=0,r=0,g=0,b=0;
            for(int k=-radius;k<=radius;k++){int color=input[base+Math.max(0,Math.min(length-1,k))*step];a+=color>>>24;r+=(color>>>16)&255;g+=(color>>>8)&255;b+=color&255;}
            for(int x=0;x<length;x++){output[base+x*step]=(int)(a/count)<<24|(int)(r/count)<<16|(int)(g/count)<<8|(int)(b/count);
                int remove=input[base+Math.max(0,x-radius)*step],add=input[base+Math.min(length-1,x+radius+1)*step];a+=(add>>>24)-(remove>>>24);r+=((add>>>16)&255)-((remove>>>16)&255);g+=((add>>>8)&255)-((remove>>>8)&255);b+=(add&255)-(remove&255);}
        }
    }
}
