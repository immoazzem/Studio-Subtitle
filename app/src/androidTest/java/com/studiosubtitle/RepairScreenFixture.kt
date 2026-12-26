package com.studiosubtitle

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

open class RepairScreenFixture : ArchiveQaFixture() {
    protected fun waitFor(label:String, f:()->Boolean) {
        val limit=SystemClock.elapsedRealtime()+25_000
        while(!f()) {
            if(SystemClock.elapsedRealtime()>=limit) throw AssertionError("Timed out: "+label+"; stage="+vm.state.value.stage+"; error="+vm.state.value.error)
            SystemClock.sleep(35)
        }
    }
    // No Compose test frame clock: the production Choreographer/main Looper owns all sheet and
    // dialog construction even while the real IO worker is publishing state. One actual screen
    // click per user action; read only this isolated Studio package's visible accessibility tree.
    protected fun uiNode(n:AccessibilityNodeInfo?, label:String, description:Boolean=false):AccessibilityNodeInfo? {
        if(n==null) return null
        if(n.isVisibleToUser && (n.contentDescription?.toString()==label || !description && n.text?.toString()==label)) return n
        for(i in 0 until n.childCount) uiNode(n.getChild(i),label,description)?.let{return it}
        return null
    }
    protected fun root() = inst.uiAutomation.rootInActiveWindow?.takeIf { it.packageName?.toString()==app.packageName }
    protected fun expose(n:AccessibilityNodeInfo?, action:Int):Boolean {
        if(n==null || !n.isVisibleToUser)return false
        for(i in 0 until n.childCount) if(expose(n.getChild(i),action))return true
        return n.isEnabled && n.actionList.any{it.id==action} && n.performAction(action)
    }
    protected fun click(label:String, description:Boolean=false) {
        var allowScrollAt=SystemClock.elapsedRealtime()+1_000
        waitFor("enabled Android screen action: "+label) {
            val window=root()
            var node=uiNode(window,label,description)
            while(node!=null) {
                if(node.isEnabled && node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@waitFor true
                node=node.parent
            }
            if(!description && SystemClock.elapsedRealtime()>=allowScrollAt) {
                if(!expose(window,AccessibilityNodeInfo.ACTION_EXPAND)) expose(window,AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                allowScrollAt=SystemClock.elapsedRealtime()+600
            }
            false
        }
    }
    protected fun tools() = click("Project tools",description=true)
    protected fun action(t:Boolean) {
        tools()
        if(t) click("Translate to English") else { click("Transcribe again"); click("Run again") }
    }
    protected fun prompt(t:Boolean,missing:Boolean=false) {
        tools()
        if(t) click("Translate to English") else click("Repair selected models")
        val title=if(t) {
            if(missing) "Download the offline translator?" else "Replace the offline translator?"
        } else "Replace damaged speech models?"
        waitFor("visible Android dialog: "+title) { uiNode(root(),title)!=null }
    }
}
