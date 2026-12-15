package com.android.browser;

import android.webkit.WebView;

public class ReaderModeHelper {
    private static final String READER_JS =
            "(function(){"
            + "if(window.__brReaderActive){location.reload();return;}"
            + "window.__brReaderActive=true;"
            + "var title=document.title||'';"
            + "var h1=document.querySelector('h1');"
            + "if(h1&&h1.innerText.trim().length>3){title=h1.innerText.trim();}"
            + "var root=document.querySelector('article')||document.querySelector('main');"
            + "if(!root||root.innerText.trim().length<200){"
            + "  var best=document.body,bestScore=0;"
            + "  var nodes=document.querySelectorAll('div,section,article,main');"
            + "  for(var i=0;i<nodes.length;i++){"
            + "    var ps=nodes[i].querySelectorAll('p');"
            + "    var score=0;"
            + "    for(var j=0;j<ps.length;j++){score+=ps[j].innerText.trim().length;}"
            + "    if(score>bestScore){bestScore=score;best=nodes[i];}"
            + "  }"
            + "  root=best;"
            + "}"
            + "var clone=root.cloneNode(true);"
            + "var bad=clone.querySelectorAll('script,style,noscript,iframe,img,picture,svg,video,audio,canvas,figure,nav,header,footer,aside,form,button,input,select,.ad,.ads,.advertisement,[role=banner],[role=navigation]');"
            + "for(var k=0;k<bad.length;k++){bad[k].remove();}"
            + "var html=clone.innerHTML;"
            + "var css='body{margin:0;padding:0;font-family:Georgia,serif;line-height:1.65;font-size:18px;background:#ffffff;color:#1f1f1f;}'"
            + "+'#br-content{max-width:680px;margin:0 auto;padding:20px 20px 60px 20px;word-wrap:break-word;}'"
            + "+'#br-content pre,#br-content code{white-space:pre-wrap;font-size:0.9em;}'"
            + "+'h1.br-title{font-family:sans-serif;line-height:1.25;margin:0 0 18px 0;font-size:1.5em;}';"
            + "var safeTitle=title.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');"
            + "document.head.innerHTML='<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>'+css+'</style>';"
            + "document.body.className='';"
            + "document.body.innerHTML='<div id=\"br-content\"><h1 class=\"br-title\">'+safeTitle+'</h1>'+html+'</div>';"
            + "window.scrollTo(0,0);"
            + "})();";

    public static void toggle(WebView webView) {
        if (webView == null) return;
        webView.evaluateJavascript(READER_JS, null);
    }
}
