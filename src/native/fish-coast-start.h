#include <math.h>
#include "fish-start-size.h"

#define WIDTH FISH_START_WIDTH
#define COAST_STORAGE _Thread_local
#define COAST_DARK start_dark
static _Thread_local BOOL start_dark;
static const UINT dpi=96;
static const BOOL contrast=FALSE,issue=FALSE,motion_enabled=TRUE;
static const COLORREF background=RGB(229,247,240),text=RGB(19,38,43);
static int px(int n) { return n; }
static int logical_height(void) { return FISH_START_HEIGHT; }
#include "fish-coast.h"
#undef COAST_DARK
#undef COAST_STORAGE
#undef WIDTH

static BOOL prepare_start_coast(BOOL dark) {
    if (dark!=start_dark) {
        start_dark=dark;
        reset_art();
    }
    return prepare_coast(FISH_START_WIDTH,FISH_START_HEIGHT,0,0) && coast;
}

static void paint_start_coast(HDC dc,const RECT *r,BOOL plain,BOOL dark,BOOL moving,ULONGLONG elapsed) {
    int w=r->right-r->left,h=r->bottom-r->top;
    if (!plain && prepare_start_coast(dark)) {
        /* There is no measured startup percent: one advancing swell gives way
           to continuous eastbound ripples, and only Java decides when to close. */
        double travel=moving ? -expm1(-(double)elapsed/930.) : 0;
        double phase=moving ? elapsed*.00072 : 0;
        compose_shore(.40*travel,phase);
        for (int k=-1;k<=1;k++) {
            double cx=126.5+k*19,cy=FISH_START_HEIGHT*.5;
            double beat=moving ? .5+.5*cos(6.28318530718*((elapsed%1920)/1920.-(k+1)*.15)) : .50;
            DWORD well=over(dark ? 0x94a7ba : 0x367787,dark ? 0xd7e9f4 : 0x254751,coverage(beat));
            DWORD rim=dark ? 0x414d5c : 0xe7fff7;
            for (int y=(int)cy-7;y<=(int)cy+7;y++) for (int x=(int)cx-7;x<=(int)cx+7;x++) {
                double d=hypot(x+.5-cx,y+.5-cy);
                DWORD *p=art_bits+(size_t)y*art_w+x;
                *p=over(over(*p,rim,coverage(7.05-d)),well,coverage(6.3-d));
            }
        }
        SetStretchBltMode(dc,HALFTONE);
        SetBrushOrgEx(dc,0,0,NULL);
        StretchBlt(dc,0,0,w,h,art_dc,0,0,art_w,art_h,SRCCOPY);
        return;
    }
    COLORREF ground=plain ? GetSysColor(COLOR_WINDOW) : dark ? RGB(23,28,33) : background;
    COLORREF dots=plain ? GetSysColor(COLOR_WINDOWTEXT) : dark ? RGB(216,232,245) : text;
    SetDCBrushColor(dc,ground);
    FillRect(dc,r,GetStockObject(DC_BRUSH));
    HGDIOBJ pen=SelectObject(dc,GetStockObject(NULL_PEN)),brush=SelectObject(dc,GetStockObject(DC_BRUSH));
    SetDCBrushColor(dc,dots);
    for (int k=-1;k<=1;k++) {
        int cx=MulDiv(253+38*k,w,2*FISH_START_WIDTH),rad=max(1,MulDiv(6,w,FISH_START_WIDTH));
        Ellipse(dc,cx-rad,h/2-rad,cx+rad,h/2+rad);
    }
    SelectObject(dc,brush); SelectObject(dc,pen);
}
