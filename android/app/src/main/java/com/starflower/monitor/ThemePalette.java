package com.starflower.monitor;

/** Semantic colors shared by pages, native controls and floating panels. */
final class ThemePalette {
    final boolean night;
    final int bg,ink,muted,green,soft,line,surface,red,onGreen;
    ThemePalette(boolean night){
        this.night=night;
        bg=night?0xff101a16:0xfff2f6f3;
        surface=night?0xff1b2922:0xffffffff;
        ink=night?0xffe2eee6:0xff233e34;
        muted=night?0xffa4b9ad:0xff72857b;
        green=night?0xff8ed5b5:0xff21684f;
        soft=night?0xff283e32:0xffe9f3ec;
        line=night?0xff486151:0xffccdcd1;
        red=night?0xffffaaa1:0xffa2453d;
        onGreen=night?0xff123b2b:0xffffffff;
    }
    int reading(int color){
        if(!night)return color;
        int r=(color>>16)&255,g=(color>>8)&255,b=color&255;
        return 0xff000000|((r+(255-r)/2)<<16)|((g+(255-g)/2)<<8)|(b+(255-b)/2);
    }
    static int mode(int value){return value>=0&&value<=2?value:0;}
    static boolean night(int mode,boolean systemNight){return mode(mode)==2||(mode(mode)==0&&systemNight);}
}
