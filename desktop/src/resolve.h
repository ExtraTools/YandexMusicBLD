/* Part of jobs.c. A single producer (media) borrows the account worker
 * for small authenticated lookups. Neither a refresh token nor an account
 * object crosses the queue. The transfer continues while the account
 * thread serves new UI requests. All mailbox changes use gate. */
typedef struct {
    const char *id,*quality;
    BldText *out;
    int result;
} Lookup;
static Lookup *pending_lookup;
static char media_scope[65];

static void yield_background_locked(int playing){
    if(service&&network.active[0]&&(network.priority==1||
       (playing&&(equal(network.active,"news")||equal(network.active,"updates")))))bld_cancel(service);
}
static void remember_scope(int result){
    char ns[65]={0};
    if(result==BLD_OK&&bld_media_scope(service,ns)!=BLD_OK)ns[0]=0;
    LOCK();
    if(stopping||interrupted(service))ns[0]=0;
    memcpy(media_scope,ns,sizeof ns);
    UNLOCK();
}

static int lookup_audio(void *user,const char *id,const char *quality,BldText *out){
    (void)user;
    Lookup req={id,quality,out,BLD_CANCELLED};
    LOCK();
    if(stopping||!service||!transfer||interrupted(transfer)||pending_lookup){
        UNLOCK();
        return BLD_CANCELLED;
    }
    yield_background_locked(equal(media.active,"stream"));
    pending_lookup=&req;
    SIGNAL();
    /* An executing lookup keeps the stack frame alive, even on shutdown. */
    while(pending_lookup==&req)WAIT();
    UNLOCK();
    return req.result;
}
static void serve_lookup_locked(void){
    Lookup *req=pending_lookup;
    put_string(network.active,sizeof network.active,"lookup");
    network.priority=6;
    bld_job_begin(service);
    UNLOCK();
    int result=bld_resolve_audio(service,req->id,req->quality,req->out);
    LOCK();
    bld_job_end(service);
    network.active[0]=0;
    network.priority=0;
    req->result=result;
    pending_lookup=NULL;
    SIGNAL();
}
static void cancel_media_locked(void){
    if(transfer)bld_cancel(transfer);
    if(pending_lookup){
        if(equal(network.active,"lookup"))bld_cancel(service);
        else{
            pending_lookup->result=BLD_CANCELLED;
            pending_lookup=NULL;
            SIGNAL();
        }
    }
}
