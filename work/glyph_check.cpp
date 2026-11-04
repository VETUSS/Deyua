#include <cstdio>
#include <string>
#include <vector>
#include <cmath>
#include "edge_face.hpp"
using namespace spk::vface;
int main(){
    const char* faces[] = {"regular","bold","narrow"};
    for(int face=0;face<3;++face){
        const char* t = "KODAK PORTRA 400";
        double size_mm = 1.709, hscale=1.0, track=0.06;
        double x=0, minx=1e9,maxx=-1e9,miny=1e9,maxy=-1e9;
        int nc=0;
        for(const char* p=t; *p; ++p){
            const GlyphInfo* gi = glyph(face, *p);
            if(!gi){ x += 0.5*size_mm; continue; }
            for(int ci=0;ci<int(gi->ncontours);++ci){
                const ContourInfo& c = kContours[gi->contour0+ci];
                const int16_t* q = contour(c);
                ++nc;
                for(int k=0;k<int(c.n);++k){
                    double dx = x + double(q[2*k])*0.001*size_mm*hscale;
                    double dy = double(q[2*k+1])*0.001*size_mm;
                    if(dx<minx)minx=dx; if(dx>maxx)maxx=dx;
                    if(dy<miny)miny=dy; if(dy>maxy)maxy=dy;
                }
            }
            x += double(gi->adv)*0.001*size_mm + track;
        }
        printf("%-8s width=%.3f mm  x[%.3f,%.3f] y[%.3f,%.3f] contours=%d\n", faces[face], x, minx,maxx,miny,maxy,nc);
    }
    // cap height check
    const GlyphInfo* H = glyph(1,'H');
    printf("bold H adv=%.1f contours=%d\n", H->adv, int(H->ncontours));
    return 0;
}
