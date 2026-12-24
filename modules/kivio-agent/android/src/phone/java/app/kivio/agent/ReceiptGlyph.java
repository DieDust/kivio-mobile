package app.kivio.agent;

import java.util.Arrays;

/** Segment one ambiguous character in a uniform run of Han text. Neither
 * the desired character nor the user's text is an input to the crop. */
final class ReceiptGlyph {
    final int width, height;
    final int[] phrase, glyph;
    private ReceiptGlyph(int pitch,int height,int bg){
        width=4*pitch;
        this.height=height;
        phrase=new int[width*height];
        glyph=new int[width/2*height];
        Arrays.fill(phrase,bg);
        Arrays.fill(glyph,0xffffffff);
    }
    void close(){Arrays.fill(phrase,0);Arrays.fill(glyph,0);}

    private static int distance(int c,int bg){
        return Math.max(Math.abs((c>>16&255)-(bg>>16&255)),
            Math.max(Math.abs((c>>8&255)-(bg>>8&255)),Math.abs((c&255)-(bg&255))));
    }
    private static int gap(int[] columns,int near,int window){
        for(int d=0;d<=window;d++)for(int x:new int[]{near-d,near+d}){
            if(x<1 || x>=columns.length-1 || columns[x]>0)continue;
            int a=x,b=x;
            while(a>0 && columns[a-1]==0)a--;
            while(b+1<columns.length && columns[b+1]==0)b++;
            if(b-a>window*2)return -1;
            return (a+b+1)/2;
        }
        return -1;
    }
    static ReceiptGlyph extract(int[] pixels,int w,int h,int position,int count){
        if(h<20 || h>240 || w<h*3 || w>4096 || w*h!=pixels.length || count<4 || count>24 ||
            position<1 || position+1>=count)return null;
        int bg=0,votes=0;
        for(int c:pixels){
            if(votes==0)bg=c;
            votes+=c==bg?1:-1;
        }
        int peak=0,flat=0;
        for(int c:pixels){if(c==bg)flat++;peak=Math.max(peak,distance(c,bg));}
        if(flat*2<pixels.length || peak<80)return null;
        int[] columns=new int[w];
        int left=w,top=h,bottom=-1;
        for(int i=0;i<pixels.length;i++){
            if(distance(pixels[i],bg)*2<peak)continue;
            int x=i%w,y=i/w;
            columns[x]++;
            left=Math.min(left,x);
            top=Math.min(top,y);
            bottom=Math.max(bottom,y);
        }
        int ink=bottom-top+1;
        if(ink<16 || ink*2<h || top<1 || bottom>=h-1)return null;
        int rough=Math.round(ink*1.08f);
        int[] cuts=new int[count];
        int first=gap(columns,left+rough-2,rough/6);
        if(first<0)return null;
        cuts[1]=first;
        for(int i=2;i<count;i++){
            int estimate=cuts[i-1]+Math.round((cuts[i-1]-left+2f)/(i-1));
            cuts[i]=gap(columns,estimate,rough/8);
            if(cuts[i]<0)return null;
        }
        int pitch=Math.round((cuts[count-1]-first)/(float)(count-2));
        if(pitch<ink*9/10 || pitch>ink*5/4)return null;
        for(int i=2;i<count;i++)if(Math.abs(cuts[i]-cuts[i-1]-pitch)>pitch/10)return null;
        int center=(cuts[position]+cuts[position+1]+1)/2;
        int from=center-pitch*3/2;
        int start=top-Math.round(pitch*3f/8);
        int height=Math.round(pitch*5f/3);
        if(from<0 || from+3*pitch>w)return null;
        ReceiptGlyph crop=new ReceiptGlyph(pitch,height,bg);
        for(int y=0;y<height;y++){
            int yy=start+y;
            if(yy<0 || yy>=h)continue;
            System.arraycopy(pixels,yy*w+from,crop.phrase,y*crop.width+pitch/2,3*pitch);
            for(int x=0;x<pitch;x++){
                int tone=(peak-distance(pixels[yy*w+from+pitch+x],bg))*255/peak;
                crop.glyph[y*crop.width/2+pitch/2+x]=0xff000000 | (tone*65793);
            }
        }
        return crop;
    }
}
