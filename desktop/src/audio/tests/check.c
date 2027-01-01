#include "../pc_audio.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
#include <windows.h>
static void delay(int ms) { Sleep(ms); }
#else
#include <unistd.h>
static void delay(int ms) { usleep(ms*1000); }
#endif
#define verify(x) do { if (!(x)) { fprintf(stderr,"line %d, %s failed (state=%d, pos=%lld)\n", __LINE__, #x, pc_audio_state(),(long long)pc_audio_position()); exit(1); } } while(0)
static unsigned char expected[32768], cover[32768];
static int png;
static void check_tags(const char *file, int tags, int art) {
    char title[128], artist[128];
    int n = -1;
    int64_t ms=pc_audio_probe(file, title,sizeof title,artist,sizeof artist,cover,sizeof cover,&n);
    printf("%s %lld ms '%s' '%s' %d bytes\n",file,(long long)ms,title,artist,n);
    verify(ms>=1900 && ms<2110);
    verify(pc_audio_probe(file,NULL,0,NULL,0,NULL,0,NULL)==ms);
    if(tags) {
        verify(!strcmp(title,"Мелодия 🎵"));
        verify(!strcmp(artist,"Лето"));
        verify(pc_audio_probe(file,title,4,NULL,0,cover,2,&n)==ms && n==0 && !strcmp(title,"М"));
        pc_audio_probe(file,NULL,0,NULL,0,cover,sizeof cover,&n);
    }
    if(art) verify(n==png && !memcmp(cover,expected,n));
}
static void silence(void) {
    float x[4]; pc_audio_levels(x);
    for(int i=0;i<4;i++) verify(x[i]==0);
}
static void until(int64_t ms) {
    for(int j=0;j<600 && pc_audio_position()<ms && pc_audio_state()!=PC_ERROR;++j) delay(5);
    verify(pc_audio_position()>=ms);
}
static void play_test(const char *path,int band) {
    verify(pc_audio_open(path));
    verify(pc_audio_state()==PC_PAUSED && pc_audio_position()==0);
    verify(pc_audio_duration()>=1900 && pc_audio_duration()<2110);
    verify(pc_audio_signal(3)>=PC_SOURCE_MP3 && pc_audio_signal(3)<=PC_SOURCE_OGG);
    verify(pc_audio_signal(4)>=8000 && pc_audio_signal(6)>0 && pc_audio_signal(7)>0);
    if(pc_audio_signal(3)==PC_SOURCE_FLAC) verify(pc_audio_signal(5)>=8);
    else verify(pc_audio_signal(5)==0);
    verify(pc_audio_play());
    float x[4], attack=0;
    for(int j=0;j<600 && pc_audio_position()<300;++j) {
        pc_audio_levels(x);
        for(int i=0;i<4;i++) verify(x[i]>=0 && x[i]<=1);
        if (x[3]>attack) attack=x[3];
        delay(5);
    }
    pc_audio_levels(x);
    printf("PCM %s %.2f %.2f %.2f attack %.2f\n",path,x[0],x[1],x[2],attack);
    verify(pc_audio_state()==PC_PLAYING && attack>0);
    verify(x[band]>0.1 && x[band]>x[(band+1)%3] && x[band]>x[(band+2)%3]);
    verify(pc_audio_pause());
    int64_t t=pc_audio_position();
    delay(80);
    verify(pc_audio_position()==t && pc_audio_state()==PC_PAUSED);
    silence();
    for(int j=0;j<7;j++) verify(pc_audio_seek(1550-j*120));
    verify(pc_audio_seek(650));
    verify(pc_audio_state()==PC_PAUSED && pc_audio_position()==650);
    verify(pc_audio_play());
    until(840);
    if (strstr(path,"wav")) {
        float old=x[0];
        pc_audio_eq("8,9,9,5,1,-4,-8,-10,-11,-11",100);
        until(1050);
        pc_audio_levels(x);
        printf("EQ bass %.2f -> %.2f\n",old,x[0]);
        verify(x[0]>old*1.1f);
        pc_audio_eq(NULL,100);
        pc_audio_volume(50);
        until(1230);
        pc_audio_levels(x);
        verify(x[0]<old*0.65f && x[0]>old*0.35f);
    }
    pc_audio_volume(0);
    until(1400);
    silence();
    pc_audio_volume(100);
    verify(pc_audio_seek(1740));
    for(int i=0;i<600 && pc_audio_state()!=PC_ENDED;++i) delay(5);
    verify(pc_audio_state()==PC_ENDED && pc_audio_position()>=1900);
    silence();
    verify(pc_audio_play());
    until(90);
    verify(pc_audio_position()<1600 && pc_audio_state()==PC_PLAYING);
    pc_audio_close();
    verify(pc_audio_state()==PC_CLOSED && pc_audio_duration()==0);
}
static void handoff_test(unsigned fade) {
    verify(pc_audio_open("тест.wav") && pc_audio_play());
    until(100);
    verify(!pc_audio_prepare_next("bad.mp3",9,fade));
    verify(!pc_audio_prepare_next("тест.mp3",10,fade)); /* different rate */
    verify(pc_audio_prepare_next("тест.flac",11,fade));
    pc_audio_cancel_next();
    verify(pc_audio_signal(8)==0 && pc_audio_signal(3)==PC_SOURCE_WAV);
    verify(pc_audio_prepare_next("тест.flac",12,fade));
    verify(!pc_audio_prepare_next("тест.wav",13,fade));
    verify(pc_audio_seek(750)); /* seeking invalidates the plan */
    verify(pc_audio_prepare_next("тест.flac",14,fade));
    for (int i=0;i<800 && pc_audio_signal(8)!=14;++i) {
        delay(5);
        int state=pc_audio_tick((uint64_t)i*5+5000);
        verify(state==PC_PLAYING || state==PC_LOADING);
    }
    verify(pc_audio_signal(8)==14 && pc_audio_signal(3)==PC_SOURCE_FLAC);
    verify(pc_audio_signal(4)==48000 && pc_audio_signal(5)==16);
    verify(pc_audio_position()>=fade && pc_audio_position()<(int64_t)fade+500);
    verify(pc_audio_prepare_next("тест.wav",15,0));
    verify(pc_audio_pause());
    pc_audio_cancel_next();
    verify(pc_audio_seek(920) && pc_audio_play());
    until(1040);
    pc_audio_close();
    verify(!pc_audio_signal(3) && !pc_audio_signal(8));
    printf("PASS handoff with %u ms overlap\n",fade);
}
static void switch_output(void) {
    char text[16384];
    verify(pc_audio_open("тест.flac") && pc_audio_play());
    until(160);
    verify(pc_audio_outputs(text,sizeof text)==0 && *text);
    verify(!pc_audio_choose(99));
    verify(pc_audio_pause());
    int64_t held=pc_audio_position();
    verify(pc_audio_choose(1) && pc_audio_position()==held && pc_audio_state()==PC_PAUSED);
    verify(pc_audio_outputs(text,sizeof text)>0);
    verify(pc_audio_play());
    until(held+90);
    verify(pc_audio_choose(0));
    until(held+240);
    verify(pc_audio_signal(3)==PC_SOURCE_FLAC);
    pc_audio_close();
    puts("PASS output changes preserve paused and playing sample positions");
}
int main(int argc,char **argv) {
    (void)argv; setbuf(stdout,NULL);
    FILE *f=fopen("cover.png","rb");
    verify(f!=NULL);
    png=(int)fread(expected,1,sizeof expected,f); fclose(f);
    verify(png>8);
    check_tags("тест.mp3",1,1); check_tags("тест.flac",1,1);
    check_tags("тест.ogg",1,0); check_tags("тест.wav",1,0);
    check_tags("v23.mp3",1,1); check_tags("ape.mp3",1,1);
    verify(pc_audio_probe("bad.mp3",NULL,0,NULL,0,NULL,0,NULL)<0);
    verify(!pc_audio_open("bad.mp3") && pc_audio_state()==PC_ERROR);
    verify(!pc_audio_open("empty.wav") && !pc_audio_play());
    if (argc>1) return 0;
    play_test("тест.wav",0); play_test("тест.mp3",1); play_test("тест.flac",2); play_test("тест.ogg",0);
    handoff_test(0); handoff_test(400);
    switch_output();
    puts("PASS");
    return 0;
}
