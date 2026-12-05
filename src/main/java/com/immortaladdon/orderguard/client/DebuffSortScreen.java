package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.debuff.*;
import com.immortaladdon.orderguard.client.presentation.SortMenuLayout;
import com.tearhpi.uikit.layout.UiRect;
import com.tearhpi.uikit.theme.UiTheme;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Tooltip;
import java.util.*;

/** Client-only preferences. Saving does not send a packet or modify a registry. */
public final class DebuffSortScreen extends OrderGuardScreen {
    private final Screen parent;
    private SortMenuLayout layout;
    private DebuffSnapshot snapshot;
    private List<Integer> order=new ArrayList<>();
    private int page;
    private boolean enabled=true,loaded;
    private String status="保存后立即更新本机图标顺序";
    public DebuffSortScreen(Screen parent){super("异常图标排序");this.parent=parent;}
    @Override protected void beforeLayout(){
        if(loaded)return;loaded=true;
        try{snapshot=DebuffSnapshot.capture();enabled=OrderGuardMod.config().debuffDisplaySort;for(int i:DebuffPresentation.order(snapshot))order.add(i);}
        catch(RuntimeException error){status="异常列表不可用，请查看日志";OrderGuardMod.LOG.error("[序衡] 异常排序列表读取失败",error);}
    }
    @Override protected void layout(UiRect window){layout=SortMenuLayout.within(window.x(),window.y(),window.w(),window.h());rebuild();}
    private void rebuild(){
        clearWidgets();page=Math.max(0,Math.min(page,layout.pageCount(order.size())-1));
        button(layout.x(),window().y()+36,100,enabled?"显示排序：开启":"显示排序：关闭",()->{enabled=!enabled;rebuild();});
        button(layout.x()+106,window().y()+36,100,"按来源分组",()->{
            order.sort(Comparator.comparing(i->snapshot.contract.entries().get(i).id()));enabled=true;rebuild();
        }).active=snapshot!=null;
        int from=page*layout.rows();
        for(int row=0;row<layout.rows()&&from+row<order.size();row++){
            int index=from+row,wire=order.get(index);String id=snapshot.contract.entries().get(wire).id();
            String label=(index+1)+". "+snapshot.type(wire).effect().getDisplayName().getString();
            var entry=button(layout.x(),layout.rowY(row),layout.width()-52,font.plainSubstrByWidth(label,layout.width()-64),()->{});
            entry.setTooltip(Tooltip.create(Component.literal(id)));
            button(layout.x()+layout.width()-48,layout.rowY(row),20,"↑",()->move(index,-1)).active=index>0;
            button(layout.x()+layout.width()-24,layout.rowY(row),20,"↓",()->move(index,1)).active=index+1<order.size();
        }
        int y=layout.footerTop()-26;
        button(layout.x(),y,60,"上一页",()->{page--;rebuild();}).active=page>0;
        button(layout.x()+layout.width()-60,y,60,"下一页",()->{page++;rebuild();}).active=page+1<layout.pageCount(order.size());
        button(layout.x(),layout.footerTop(),80,"保存显示顺序",this::save).active=snapshot!=null;
        button(layout.x()+86,layout.footerTop(),80,"恢复稳定顺序",()->{order.clear();for(int i=0;i<snapshot.size();i++)order.add(i);enabled=true;rebuild();}).active=snapshot!=null;
        button(layout.x()+layout.width()-52,layout.footerTop(),52,"返回",this::onClose);
    }
    private void move(int index,int delta){Collections.swap(order,index,index+delta);page=(index+delta)/layout.rows();enabled=true;rebuild();}
    private void save(){
        try{
            synchronized(OrderGuardConfig.class){
                var next=OrderGuardConfig.read(OrderGuardConfig.path());next.debuffDisplaySort=enabled;
                var ids=new ArrayList<String>();for(int i:order)ids.add(snapshot.contract.entries().get(i).id());
                for(String id:next.debuffDisplayOrder)if(!ids.contains(id))ids.add(id); // Keep preferences for temporarily absent DLC.
                next.debuffDisplayOrder=List.copyOf(ids);next.saveChecked(OrderGuardConfig.path());
                var live=OrderGuardMod.config();live.debuffDisplaySort=next.debuffDisplaySort;
                live.debuffDisplayOrder=next.debuffDisplayOrder;live.debuffGroupOrder=next.debuffGroupOrder;
            }
            status="已保存，本机图标顺序已更新";
        }catch(Exception error){status="保存失败，原设置保留";OrderGuardMod.LOG.error("[序衡] 异常显示排序保存失败",error);}
    }
    @Override protected void renderContent(GuiGraphics graphics,int x,int y,float tick){
        heading(graphics,"仅调整本机图标；效果强度和持续时间保持原规则");
        graphics.drawCenteredString(font,(page+1)+" / "+layout.pageCount(order.size()),Math.round(window().centerX()),layout.footerTop()-20,UiTheme.T2);
        graphics.drawCenteredString(font,font.plainSubstrByWidth(status,layout.width()),Math.round(window().centerX()),window().bottom()-16,UiTheme.GOLD);
    }
    @Override protected boolean contentScrolled(double x,double y,double delta){if(delta==0)return false;page+=delta<0?1:-1;rebuild();return true;}
    @Override public void onClose(){minecraft.setScreen(parent);}
}
