package com.luogen.filehub.ui

/**
 * 文档编辑用的页面脚本。要点：点工具栏按钮时 WebView 会失焦、选区丢失，
 * 所以每次选择变化都把 Range 存起来，执行命令前先 focus + 还原选区，否则 execCommand 一律无效。
 */
internal const val DOC_EDITOR_JS = """
(function(){
  if(window.__docReady) return; window.__docReady=true;
  window.__range=null;
  function paper(){return document.querySelector('.paper');}
  function saveSel(){var s=window.getSelection(); if(s&&s.rangeCount>0){try{window.__range=s.getRangeAt(0).cloneRange();}catch(e){}}}
  document.addEventListener('selectionchange',saveSel);
  window.__saveSel=saveSel;
  function restore(){
    var p=paper(); if(!p) return null;
    p.focus();
    var s=window.getSelection();
    if(window.__range){try{s.removeAllRanges();s.addRange(window.__range);}catch(e){}}
    return s;
  }
  window.startEdit=function(){var p=paper(); if(!p)return; p.setAttribute('contenteditable','true'); document.body.classList.add('editing'); p.focus();};
  window.stopEdit=function(){var p=paper(); if(!p)return; p.removeAttribute('contenteditable'); document.body.classList.remove('editing');};
  window.applyCmd=function(cmd,val){
    var s=restore(); if(!s) return 'no-paper';
    try{document.execCommand('styleWithCSS',false,true);}catch(e){}
    try{document.execCommand(cmd,false,(val===undefined?null:val));}catch(e){}
    saveSel(); return 'ok';
  };
  window.setFontSize=function(px){
    var s=restore(); if(!s) return;
    document.execCommand('fontSize',false,'7');
    var fonts=paper().querySelectorAll('font[size="7"]');
    for(var i=0;i<fonts.length;i++){
      var sp=document.createElement('span'); sp.style.fontSize=px+'px';
      while(fonts[i].firstChild){sp.appendChild(fonts[i].firstChild);}
      fonts[i].parentNode.replaceChild(sp,fonts[i]);
    }
    saveSel();
  };
  window.setColor=function(kind,hex){ restore(); document.execCommand('styleWithCSS',false,true); document.execCommand(kind,false,hex); saveSel(); };
  window.insertTable=function(rows,cols){
    var s=restore(); if(!s) return;
    var html='<table>';
    for(var r=0;r<rows;r++){ html+='<tr>'; for(var c=0;c<cols;c++){ html+='<td>&nbsp;</td>'; } html+='</tr>'; }
    html+='</table><p><br></p>';
    document.execCommand('insertHTML',false,html); saveSel();
  };
  window.insertLink=function(url,text){
    var s=restore(); if(!s) return;
    if(s.isCollapsed){
      var t=(text&&text.length)?text:url;
      document.execCommand('insertHTML',false,'<a href="'+url+'">'+t.replace(/</g,'&lt;')+'</a>');
    } else {
      document.execCommand('createLink',false,url);
    }
    saveSel();
  };
  window.insertImage=function(dataUrl){
    var s=restore(); if(!s) return;
    document.execCommand('insertHTML',false,'<img src="'+dataUrl+'" style="max-width:100%;height:auto"><p><br></p>');
    saveSel();
  };
  window.insertHR=function(){ var s=restore(); if(!s) return; document.execCommand('insertHorizontalRule',false,null); saveSel(); };
  window.replaceAll=function(find,repl){
    if(!find) return 0;
    var p=paper(); if(!p) return 0;
    var n=0;
    var walker=document.createTreeWalker(p,NodeFilter.SHOW_TEXT,null,false);
    var nodes=[]; while(walker.nextNode()) nodes.push(walker.currentNode);
    for(var i=0;i<nodes.length;i++){
      var t=nodes[i].nodeValue;
      if(t && t.indexOf(find)>=0){ n+=t.split(find).length-1; nodes[i].nodeValue=t.split(find).join(repl); }
    }
    return n;
  };
  window.stats=function(){
    var p=paper(); if(!p) return;
    var t=p.innerText||'';
    var chars=t.replace(/\s/g,'').length;
    var cjk=(t.match(/[\u4e00-\u9fa5]/g)||[]).length;
    var words=t.trim().split(/\s+/).filter(function(x){return x.length>0;}).length;
    var paras=p.querySelectorAll('p,h1,h2,h3,h4,h5,h6,li,tr').length;
    if(window.AndroidDoc && AndroidDoc.stats){ AndroidDoc.stats(chars,cjk,words,paras); }
  };
  window.focusPaper=function(){ var p=paper(); if(p) p.focus(); };
})();
"""
