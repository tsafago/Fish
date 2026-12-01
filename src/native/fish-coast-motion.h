#ifndef FISH_COAST_MOTION_H
#define FISH_COAST_MOTION_H
#include <math.h>

static double coast_line(double normalized_y) {
    static const double knots[]={225,240,258,270,262,248,244,251,274,298,307,300,292,293,310,329,339};
    double v=fmin(1,fmax(0,normalized_y))*16;
    int i=min(15,(int)v); double t=v-i,p=knots[max(0,i-1)],a=knots[i],b=knots[i+1],q=knots[min(16,i+2)];
    return a+.5*t*((b-p)+t*((2*p-5*a+4*b-q)+t*(3*a-3*b+q-p)));
}
#endif
