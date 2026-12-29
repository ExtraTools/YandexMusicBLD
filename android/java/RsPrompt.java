package app.local.yandexmusicbld;

import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/**
 * Compact RS sheet for choices, confirmations and input. Explicit buttons
 * and cancellation use the same callbacks as the native Android dialogs.
 * Download queues use a recycled ListView, including with larger text.
 */
final class RsPrompt {
    private final Main m;
    private CharSequence title="",message="";
    private CharSequence[] options;
    private boolean choose;
    private int chosen=-1;
    private View custom;
    private EditText input;
    private DialogInterface.OnClickListener selected;
    private DialogInterface.OnCancelListener cancelled;
    private final CharSequence[] labels=new CharSequence[3];
    private final DialogInterface.OnClickListener[] actions=new DialogInterface.OnClickListener[3];
    RsPrompt(Main host){m=host;}
    RsPrompt setTitle(CharSequence s){title=s;return this;}
    RsPrompt setMessage(CharSequence s){message=s;return this;}
    RsPrompt setView(View view){custom=view;return this;}
    RsPrompt setItems(CharSequence[] items,DialogInterface.OnClickListener action){
        options=items;selected=action;return this;
    }
    RsPrompt setSingleChoiceItems(CharSequence[] items,int active,DialogInterface.OnClickListener action){
        choose=true;chosen=active;return setItems(items,action);
    }
    RsPrompt setOnCancelListener(DialogInterface.OnCancelListener action){cancelled=action;return this;}
    private RsPrompt button(int i,CharSequence s,DialogInterface.OnClickListener action){
        labels[i]=s;actions[i]=action;return this;
    }
    RsPrompt setPositiveButton(CharSequence s,DialogInterface.OnClickListener a){return button(0,s,a);}
    RsPrompt setNegativeButton(CharSequence s,DialogInterface.OnClickListener a){return button(1,s,a);}
    RsPrompt setNeutralButton(CharSequence s,DialogInterface.OnClickListener a){return button(2,s,a);}
    private static boolean destructive(CharSequence text){
        String s=text.toString();
        return s.equals("Удалить")||s.equals("Очистить")||s.equals("Выйти")||s.equals("Убрать");
    }
    private void fire(Dialog dialog,DialogInterface.OnClickListener action,int which){
        if(!dialog.isShowing()||m.isFinishing()||m.isDestroyed())return;
        dialog.dismiss();
        if(action!=null)action.onClick(dialog,which);
    }
    private void action(RsPanel p,LinearLayout parent,int i,boolean half){
        if(labels[i]==null)return;
        boolean logout="Выйти".contentEquals(labels[0]==null?"":labels[0]);
        boolean primary=logout?i==1:i==0,red=!logout&&destructive(labels[i]);
        TextView button=m.add(parent,m.txt(labels[i].toString(),16,740,red?DANGER:primary?ON_ACCENT:PAPER),half?0:F,W,half?1:0);
        button.setMinimumHeight(dp(52));button.setMaxLines(3);button.setGravity(Gravity.CENTER);
        button.setPadding(dp(13),dp(10),dp(13),dp(10));button.setEllipsize(TextUtils.TruncateAt.END);
        button.setBackground(primary&&!red?primaryFill(dp(28)):
            rounded(red?(DANGER&0xffffff)|0x21000000:light?0x0d000000:0x14ffffff,dp(28)));
        button.setId(i==0?android.R.id.button1:i==1?android.R.id.button2:android.R.id.button3);
        button.setOnClickListener(v->fire(p.dialog,actions[i],-1-i));
    }
    private void skin(View view){
        if(view instanceof EditText){
            input=(EditText)view;input.setTextColor(PAPER);input.setHintTextColor(DIM);
            input.setTypeface(type(560));input.setTextSize(16);input.setSingleLine(true);
            input.setBackground(rounded(light?0x0c000000:0x16ffffff,dp(16)));m.inset(input,14,4);
            input.setMinimumHeight(dp(50));input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        }else if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)skin(group.getChildAt(i));
        }
    }
    private final class Option extends LinearLayout {
        final TextView word;
        final Art tick;
        Option(){
            super(m);setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(54));setPadding(dp(14),dp(8),dp(12),dp(8));
            word=m.add(this,m.txt("",16,580,PAPER),0,W,1);word.setMaxLines(3);word.setEllipsize(TextUtils.TruncateAt.END);
            tick=m.add(this,new Art(m,"check",MARK,21),28,28);
        }
        void bind(int i,Dialog dialog){
            boolean active=i==chosen&&choose;
            word.setText(options[i]);word.setTextColor(active?MARK:destructive(options[i])?DANGER:PAPER);
            tick.setVisibility(active?VISIBLE:GONE);setSelected(active);
            setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(light?0x12000000:0x1fffffff),
                rounded(active?SELECTED:Color.TRANSPARENT,dp(16)),rounded(WHITE,dp(16))));
            setOnClickListener(v->fire(dialog,selected,i));
        }
    }
    private void choices(RsPanel p){
        if(options.length<=16){
            for(int i=0;i<options.length;i++)m.add(p.content,new Option(),F,W).bind(i,p.dialog);
            return;
        }
        p.root.removeView(p.scroll);
        ListView list=m.add(p.root,new ListView(m),F,0,1);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));list.setDivider(null);
        list.setClipToPadding(false);m.inset(list,12,4);list.setItemsCanFocus(true);
        list.setAdapter(new BaseAdapter(){
            @Override public int getCount(){return options.length;}
            @Override public Object getItem(int i){return options[i];}
            @Override public long getItemId(int i){return i;}
            @Override public View getView(int i,View recycled,ViewGroup parent){
                Option row=recycled instanceof Option?(Option)recycled:new Option();
                row.bind(i,p.dialog);return row;
            }
        });
        if(choose&&chosen>=0&&chosen<options.length)list.setSelection(chosen);
    }
    Dialog create(){
        RsPanel p=new RsPanel(m,title==null?"":title.toString(),"Закрыть");
        if(cancelled!=null)p.dialog.setOnCancelListener(cancelled);
        boolean signingOut=!blood&&"Выйти".contentEquals(labels[0]==null?"":labels[0])&&labels[1]!=null;
        if(signingOut){
            p.heading();
            p.label.setVisibility(View.GONE);
            ((View)p.handle.getParent()).getLayoutParams().height=dp(36);
            p.content.setPadding(dp(16),0,dp(16),dp(16));
            TextView headline=m.add(p.content,m.txt(title.toString(),23,800,PAPER),F,W);
            headline.setGravity(Gravity.CENTER);
            if(!TextUtils.isEmpty(message)){
                m.spacer(p.content,12);
                TextView name=m.add(p.content,m.txt(message.toString(),16,400,DIM),F,W);
                name.setGravity(Gravity.CENTER);name.setId(android.R.id.message);
                if(!Core.on("offline")){name.setSingleLine();name.setEllipsize(TextUtils.TruncateAt.END);}
            }
            m.spacer(p.content,28);
            action(p,p.content,0,false);
            p.content.getChildAt(p.content.getChildCount()-1).setBackground(rounded(PANEL,dp(26)));
            m.spacer(p.content,12);action(p,p.content,1,false);
            p.prepare();p.dialog.setOnShowListener(ignored->p.size(true));return p.dialog;
        }
        if(!TextUtils.isEmpty(message)){
            TextView detail=m.add(p.content,m.txt(message.toString(),16,510,STRONG),F,W);
            if("Выйти".contentEquals(labels[0]==null?"":labels[0])){detail.setGravity(Gravity.CENTER);detail.setTextColor(DIM);}
            detail.setId(android.R.id.message);detail.setLineSpacing(dp(2),1);m.inset(detail,12,7);
        }
        if(custom!=null){
            View child=custom;
            if(custom instanceof ScrollView&&((ScrollView)custom).getChildCount()==1){
                child=((ScrollView)custom).getChildAt(0);((ScrollView)custom).removeView(child);
            }
            skin(child);
            m.add(p.content,child,F,W);
        }
        if(options!=null)choices(p);
        if(labels[0]!=null||labels[1]!=null||labels[2]!=null){
            LinearLayout foot=m.add(p.root,m.col(),F,W);m.inset(foot,16,12);
            p.content.setPadding(dp(12),0,dp(12),dp(4));
            if(labels[2]!=null){action(p,foot,2,false);if(labels[0]!=null||labels[1]!=null)m.spacer(foot,8);}
            if(labels[0]!=null&&labels[1]!=null){
                TextView measure=m.one("",16,740,PAPER);
                boolean pair=!"Выйти".contentEquals(labels[0])&&measure.getPaint().measureText(labels[0].toString())<=dp(p.width/2-55)
                        &&measure.getPaint().measureText(labels[1].toString())<=dp(p.width/2-55);
                LinearLayout row=pair?m.add(foot,m.row(),F,W):foot;
                action(p,row,pair?1:0,pair);m.spacer(row,8);action(p,row,pair?0:1,pair);
            }else action(p,foot,labels[0]!=null?0:1,false);
        }
        p.prepare();
        if(input!=null){
            p.dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            input.setOnEditorActionListener((v,id,key)->{
                if(id!=EditorInfo.IME_ACTION_DONE)return false;
                View confirm=p.dialog.findViewById(android.R.id.button1);
                if(confirm==null)return false;
                confirm.performClick();return true;
            });
            input.requestFocus();
        }
        p.dialog.setOnShowListener(ignored->{
            p.size(true);
            if(input!=null)p.root.post(()->{if(p.dialog.isShowing())input.requestFocus();});
        });
        return p.dialog;
    }
    Dialog show(){
        Dialog dialog=create();
        if(!m.isFinishing()&&!m.isDestroyed())dialog.show();
        return dialog;
    }
}
