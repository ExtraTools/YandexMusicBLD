package app.local.yandexmusicbld;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** One foreground confirmation per report. Nothing is scheduled on launch,
 * after a crash, on reconnect, on recreation, or when the log is opened. */
final class ReportPanel extends LinearLayout {
    // All state except network I/O lives on the main thread. A job never
    // captures an Activity, even if the screen changes during an upload.
    private static WeakReference<ReportPanel> visible=new WeakReference<>(null);
    private static ReportUpload running;
    private static boolean stopping,forgetResult;
    private static int resultEpoch;
    private static String result="",receipt="";
    private static int percent;
    private final Main host;
    private final TextView button,details,copy;
    private boolean sizing;
    private Dialog sheet;
    Dialog dialog(){return sheet;}

    ReportPanel(Main host){
        super(host);
        this.host=host;
        setOrientation(VERTICAL);
        button=host.add(this,host.one("",16,760,PAPER),F,52);
        button.setGravity(Gravity.CENTER);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View view,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(view,info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        button.setPadding(dp(10),0,dp(10),0);
        button.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,TypedValue.COMPLEX_UNIT_SP);
        button.setBackground(rounded(PANEL,dp(26)));
        button.setForeground(new RippleDrawable(ColorStateList.valueOf(0x23000000),null,rounded(-1,dp(26))));
        button.setOnClickListener(v->select());
        details=host.add(this,host.txt("",14,550,STRONG),F,W);
        details.setGravity(Gravity.CENTER);details.setPadding(dp(6),dp(10),dp(6),0);
        details.setTextIsSelectable(true);
        details.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        copy=host.add(this,host.one("Скопировать номер отчёта",14,700,MARK),F,48);
        copy.setGravity(Gravity.CENTER);
        copy.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,TypedValue.COMPLEX_UNIT_DIP);
        copy.setOnClickListener(v->{
            if(!current()||running!=null||resultEpoch!=Net.epoch||receipt.isEmpty())return;
            try{
                android.content.ClipData clip=android.content.ClipData.newPlainText("Номер отчёта BLD",receipt);
                host.getSystemService(android.content.ClipboardManager.class).setPrimaryClip(clip);
                if(android.os.Build.VERSION.SDK_INT<33)host.toast("Номер отчёта скопирован");
            }catch(SecurityException unavailable){host.toast("Буфер обмена недоступен");}
        });
        setTag("rs-journal-send");
        refresh();
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        visible=new WeakReference<>(this);refresh();
    }
    @Override protected void onDetachedFromWindow(){
        if(visible.get()==this)visible.clear();
        if(sheet!=null){sheet.dismiss();sheet=null;}
        super.onDetachedFromWindow();
    }
    private void refresh(){
        if(resultEpoch!=Net.epoch)result=receipt="";
        copy.setVisibility(running==null&&!receipt.isEmpty()?VISIBLE:GONE);
        String label=running==null?"Отправить журнал":stopping?"Останавливаем…":
            percent<0?"Отменить подготовку":"Отменить отправку · "+percent+"%";
        button.setText(label);button.setContentDescription(label);
        button.setEnabled(running==null||!stopping);
        details.setVisibility(result.isEmpty()?GONE:VISIBLE);
        if(!result.contentEquals(details.getText()))details.setText(result);
    }
    private static void redraw(){
        ReportPanel panel=visible.get();
        if(panel!=null)panel.refresh();
    }
    private boolean current(){
        return isAttachedToWindow()&&!host.isDestroyed()&&!host.isFinishing()&&host.active&&
            "journal".equals(host.page)&&visible.get()==this;
    }
    private void select(){
        if(!current()||sizing||sheet!=null&&sheet.isShowing())return;
        if(running!=null){cancel();return;}
        ReportUpload.Endpoint server=ReportUpload.Endpoint.parse(host.getString(R.string.diagnostics_host),
            host.getString(R.string.diagnostics_pair));
        if(server==null){
            sheet=new RsPrompt(host).setTitle("Отправка журнала")
                .setMessage("Сервер пока не подключён. Можно сохранить журнал в TXT и передать его лично.")
                .setPositiveButton("Сохранить TXT",(d,i)->host.act("export"))
                .setNegativeButton("Закрыть",null).show();
            return;
        }
        if(on("offline")){host.toast("Для отправки выключи офлайн-режим");return;}
        sizing=true;
        Journal.size(size->{
            sizing=false;
            if(!current()||running!=null)return;
            if(size==0){host.toast("Журнал пока пуст");return;}
            String volume=size<1_000_000L?Math.max(1,(size+999)/1000)+" КБ":host.mb(size);
            int account=Net.epoch;
            sheet=new RsPrompt(host).setTitle("Отправить журнал?")
                .setMessage("Получатель · "+server.recipient()+"\nДо сжатия · около "+volume+"\nЛимит после сжатия · 100 МБ"+
                    "\n\nОтправится весь журнал, включая прошлые сеансы. В нём есть время, действия, версия приложения, "+
                    "задержки и ошибки. Сервер увидит IP-адрес.\n\nЧтобы передать только часть событий, сохрани TXT и выбери фрагмент.")
                .setPositiveButton("Отправить",(d,i)->{
                    if(!current()||running!=null||account!=Net.epoch)return;
                    if(on("offline")){host.toast("Включён офлайн-режим");return;}
                    start(server,account);
                }).setNegativeButton("Отмена",null).show();
        });
    }
    static void cancel(){
        if(running==null||stopping)return;
        stopping=true;running.cancel();redraw();
    }
    static void forget(){
        result=receipt="";forgetResult=true;cancel();redraw();
    }
    private static void start(ReportUpload.Endpoint server,int account){
        ReportUpload job=new ReportUpload(server,Updates.name(),app.getCacheDir(),
            url->(HttpsURLConnection)url.openConnection(),()->account!=Net.epoch||on("offline"));
        running=job;stopping=forgetResult=false;percent=-1;result=receipt="";redraw();
        Journal.transfer(report->job.send(
            report::writeTo,
            value->Net.ui.post(()->{if(running==job&&!stopping){percent=value;redraw();}})),ok->{
                if(running!=job)return;
                resultEpoch=account;
                boolean show=!forgetResult&&account==Net.epoch;
                receipt=show&&ok?job.receipt:"";
                String sent=job.wireBytes<1_000_000?Math.max(1,(job.wireBytes+999)/1000)+" КБ":
                    String.format(java.util.Locale.forLanguageTag("ru"),"%.1f МБ",job.wireBytes/1_000_000f);
                result=!show?"":ok?"Журнал отправлен · "+sent+"\n№ "+receipt:failure(job);
                running=null;stopping=false;redraw();
            });
    }
    private static String failure(ReportUpload job){
        if(job.bodySent&&(job.status==0||job.status==201||job.status==502||job.status==504))
            return "Подтверждения нет. Сервер мог уже сохранить журнал.";
        if(stopping)return job.prepared?"Отправка остановлена. Подтверждения сервера нет.":"Подготовка отменена";
        if(job.timedOut)return "Сервер долго не отвечает. Проверь подключение.";
        if(job.certificateError)return "Не удалось проверить сертификат сервера. Журнал остался на устройстве.";
        if(job.tooLarge)return "Файл больше 100 МБ. Сохрани TXT и отправь нужный фрагмент.";
        if(job.status==413)return "Журнал превышает лимит сервера. Сохрани TXT и отправь нужный фрагмент.";
        if(job.status==429||job.status==503||job.status==507)return "Сервер занят. Попробуй позже.";
        if(!job.prepared)return "Не удалось подготовить журнал. Проверь свободное место.";
        return "Сервер не подтвердил отправку. Журнал остался на устройстве.";
    }
}
