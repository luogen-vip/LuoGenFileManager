package com.luogen.filehub.ui

/**
 * 文档编辑脚本。
 *
 * 之前「粗体/斜体/下划线点了没反应」有两个真原因：
 * 1) 点 Compose 按钮时 WebView 在 Android 层丢了焦点，页面 document.hasFocus() 为 false，
 *    execCommand 会被浏览器直接忽略 —— 必须先 requestFocus，再把命令延后一拍执行；
 * 2) 只靠 execCommand，选区跨节点或折叠时它静默失败，什么都不发生也没有反馈。
 * 所以现在改成「自己操作 DOM 包标签」为主、execCommand 为辅，失败时明确提示原因。
 */
internal const val DOC_EDITOR_JS = """
(function(){
  if(window.__docReady) return; window.__docReady=true;
  window.__range=null;

  function paper(){return document.querySelector('.paper');}
  function hint(m){ try{ if(window.AndroidDoc&&AndroidDoc.hint) AndroidDoc.hint(m); }catch(e){} }
  // 只记「选中的一段文字」：点工具栏时系统会把选区收回成光标，若把折叠的 Range 也存下来，
  // 之前选好的那一段就丢了 —— 这正是以前点粗体没反应的直接原因之一
  function saveSel(){
    var s=window.getSelection();
    if(s&&s.rangeCount>0){
      var r=s.getRangeAt(0);
      if(r && !r.collapsed){ try{ window.__range=r.cloneRange(); }catch(e){} }
    }
  }
  document.addEventListener('selectionchange',saveSel);

  function restore(){
    var p=paper(); if(!p) return null;
    p.focus();
    var s=window.getSelection();
    if(window.__range){try{s.removeAllRanges();s.addRange(window.__range);}catch(e){}}
    return s;
  }
  function blockOf(node){
    var n=node;
    while(n && n!==document.body){
      if(n.nodeType===1 && /^(P|DIV|H1|H2|H3|H4|H5|H6|LI|TD|TH|BLOCKQUOTE|PRE)$/.test(n.tagName)) return n;
      n=n.parentNode;
    }
    return paper();
  }
  function ancestorsOf(node){
    var a=[]; var n=node;
    while(n && n!==document.body){ a.push(n); n=n.parentNode; }
    return a;
  }
  function selectNode(el){
    var s=window.getSelection(); var r=document.createRange();
    r.selectNodeContents(el); s.removeAllRanges(); s.addRange(r); saveSel();
  }

  window.startEdit=function(){
    var p=paper(); if(!p) return;
    p.setAttribute('contenteditable','true');
    document.body.classList.add('editing');
    p.focus(); saveSel();
  };
  window.stopEdit=function(){
    var p=paper(); if(!p) return;
    p.removeAttribute('contenteditable');
    document.body.classList.remove('editing');
  };

  /* 内联样式：粗体/斜体/下划线/删除线 */
  window.toggleInline=function(tag){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里点一下，把光标放进去'); return 'no-sel'; }
    var r=s.getRangeAt(0);
    var hit=null, a=ancestorsOf(r.startContainer);
    for(var i=0;i<a.length;i++){
      if(a[i].nodeType===1 && a[i].tagName===tag && paper().contains(a[i])){ hit=a[i]; break; }
    }
    if(r.collapsed){
      try{ document.execCommand('styleWithCSS',false,true); }catch(e){}
      var c = tag==='B'?'bold':(tag==='I'?'italic':(tag==='U'?'underline':'strikeThrough'));
      var ok=false;
      try{ ok=document.execCommand(c,false,null); }catch(e){ ok=false; }
      hint(ok ? '已切换：接下来输入的字会是这个样式' : '先选中要改的文字，再点这个按钮');
      saveSel();
      return ok?'typing':'fail';
    }
    if(hit){
      var parent=hit.parentNode;
      while(hit.firstChild) parent.insertBefore(hit.firstChild, hit);
      parent.removeChild(hit);
      if(parent.normalize) parent.normalize();
      saveSel();
      return 'off';
    }
    var el=document.createElement(tag);
    try{
      el.appendChild(r.extractContents());
      r.insertNode(el);
    }catch(e){
      try{
        var frag=r.extractContents();
        var wrap=document.createElement(tag);
        wrap.appendChild(frag);
        r.insertNode(wrap);
        el=wrap;
      }catch(e2){ hint('这段选区跨了表格/图片，换个位置再试'); return 'fail'; }
    }
    selectNode(el);
    return 'on';
  };

  /* 任意样式包裹：字号、颜色、高亮、上下标 */
  window.wrapStyle=function(css, name){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里选中一段文字'); return 'no-sel'; }
    var r=s.getRangeAt(0);
    if(r.collapsed){ hint('先选中要改的文字，再点「'+(name||'这个')+'」'); return 'collapsed'; }
    var el=document.createElement('span');
    el.style.cssText=css;
    try{ el.appendChild(r.extractContents()); r.insertNode(el); }
    catch(e){ hint('这段选区跨了表格/图片，换个位置再试'); return 'fail'; }
    selectNode(el);
    return 'ok';
  };

  /* 对齐 */
  window.alignBlocks=function(v){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    var r=s.getRangeAt(0);
    var list=paper().querySelectorAll('p,div,h1,h2,h3,h4,h5,h6,li,td,th,blockquote');
    var n=0;
    for(var i=0;i<list.length;i++){
      var el=list[i];
      if(r.intersectsNode && r.intersectsNode(el)){ el.style.textAlign=v; n++; }
    }
    if(n===0){ var b=blockOf(r.startContainer); if(b){ b.style.textAlign=v; n=1; } }
    return n>0?'ok':'fail';
  };

  /* 块级：正文/标题/引用 */
  window.setBlock=function(tag){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    try{
      document.execCommand('styleWithCSS',false,true);
      if(document.execCommand('formatBlock',false,tag)) return 'ok';
    }catch(e){}
    var b=blockOf(s.getRangeAt(0).startContainer);
    if(!b||b===paper()){ hint('这行不能改成这个格式'); return 'fail'; }
    if(b.tagName.toLowerCase()===tag.toLowerCase()) return 'ok';
    var n=document.createElement(tag);
    n.innerHTML=b.innerHTML;
    b.parentNode.replaceChild(n,b);
    return 'ok';
  };

  /* 列表 / 缩进 / 撤销 / 剪切复制等，用浏览器命令（焦点已修正） */
  window.applyCmd=function(cmd,val){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    try{ document.execCommand('styleWithCSS',false,true); }catch(e){}
    var ok=false;
    try{ ok=document.execCommand(cmd,false,(val===undefined?null:val)); }catch(e){ ok=false; }
    saveSel();
    if(!ok) hint('这一步在当前位置用不了，先选中一段文字或把光标放进正文');
    return ok?'ok':'fail';
  };

  window.insertTable=function(rows,cols){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    var html='<table>';
    for(var r=0;r<rows;r++){ html+='<tr>'; for(var c=0;c<cols;c++){ html+='<td>&nbsp;</td>'; } html+='</tr>'; }
    html+='</table><p><br></p>';
    document.execCommand('insertHTML',false,html); saveSel(); return 'ok';
  };
  window.insertLink=function(url,text){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    if(s.getRangeAt(0).collapsed){
      var t=(text&&text.length)?text:url;
      document.execCommand('insertHTML',false,'<a href="'+url+'">'+t.replace(/</g,'&lt;')+'</a>');
    } else {
      document.execCommand('createLink',false,url);
    }
    saveSel(); return 'ok';
  };
  window.insertImage=function(dataUrl){
    var s=restore(); if(!s||s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    document.execCommand('insertHTML',false,'<img src="'+dataUrl+'" style="max-width:100%;height:auto"><p><br></p>');
    saveSel(); return 'ok';
  };
  window.insertHR=function(){ var s=restore(); if(!s) return 'no-sel'; document.execCommand('insertHorizontalRule',false,null); saveSel(); return 'ok'; };
  window.insertDate=function(txt){
    var s=restore(); if(!s) return 'no-sel';
    document.execCommand('insertText',false,txt); saveSel(); return 'ok';
  };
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
    hint(n>0?('已替换 '+n+' 处'):'没找到要替换的文字');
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
