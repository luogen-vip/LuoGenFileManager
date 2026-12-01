package com.luogen.filehub.ui

/**
 * 文档编辑脚本（v2.6.4 重写）。
 *
 * 之前三版「粗体/斜体/下划线点了没反应」的真实原因：
 * 1) 只靠 document.execCommand：Android WebView 里它常常「返回 true 但什么都不做」，
 *    尤其是没有任何选区、只有一根光标的时候 —— 用户点了粗体再打字，出来的还是普通字。
 * 2) 每次选区变化都保存 Range，结果点工具栏时系统把选区收成光标，把选好的那段覆盖成空选区。
 * 3) 样式只作用在「已经选中的文字」上，光标模式下没有「打字态」的概念，所以永远看不到效果。
 *
 * 这一版彻底不依赖 execCommand 做字符样式：
 * - 自己维护一个「当前打字格式」状态（粗/斜/下划线/删除线/上下标/字号/字色/高亮/艺术字）；
 * - 有选中文字时，直接把选区内容包进自己造的元素里，肉眼立刻变；
 * - 只有光标时，记下状态，并监听 input/compositionend，把「刚敲进去的那几个字」原地包起来，
 *   所以点完粗体直接打字，打出来的字当场就是粗体，再点一次粗体就关掉；
 * - 每个动作都会回报「现在是什么格式」，不会静默无反应。
 */
internal const val DOC_EDITOR_JS = """
(function(){
  if(window.__docReady) return;
  window.__docReady = true;
  window.__fmt = {b:false,i:false,u:false,s:false,sup:false,sub:false,size:0,color:'',bg:'',art:-1};
  window.__rng = null;

  function paper(){ return document.querySelector('.paper'); }
  function hint(m){ try{ if(window.AndroidDoc && AndroidDoc.hint) AndroidDoc.hint(m); }catch(e){} }
  function F(){ return window.__fmt; }

  function labelOf(k){
    return ({b:'粗体',i:'斜体',u:'下划线',s:'删除线',sup:'上标',sub:'下标'})[k] || k;
  }
  function fmtLabel(){
    var f=F(), a=[];
    if(f.b)a.push('粗体');
    if(f.i)a.push('斜体');
    if(f.u)a.push('下划线');
    if(f.s)a.push('删除线');
    if(f.sup)a.push('上标');
    if(f.sub)a.push('下标');
    if(f.size>0)a.push(f.size+'px');
    if(f.color)a.push('字色');
    if(f.bg)a.push('高亮');
    if(f.art>=0)a.push('艺术字');
    return a.length ? a.join('·') : '无';
  }
  function anyFmt(){
    var f=F();
    return f.b||f.i||f.u||f.s||f.sup||f.sub||f.size>0||f.color||f.bg||f.art>=0;
  }

  /* 只记「真的选了一段字」的选区；折叠光标不进 __rng，避免把用户选好的文字冲掉 */
  document.addEventListener('selectionchange', function(){
    var s=window.getSelection();
    if(s && s.rangeCount>0){
      var r=s.getRangeAt(0);
      if(r && !r.collapsed){ try{ window.__rng=r.cloneRange(); }catch(e){} }
    }
  });

  function sel(){
    var p=paper(); if(!p) return null;
    try{ p.focus(); }catch(e){}
    var s=window.getSelection();
    if(!s) return null;
    if(s.rangeCount===0 || s.getRangeAt(0).collapsed){
      var r=window.__rng;
      if(r){
        try{
          if(p.contains(r.startContainer) || p===r.startContainer){
            s.removeAllRanges(); s.addRange(r);
          }
        }catch(e){}
      }
    }
    return window.getSelection();
  }

  /* 艺术字样式表：渐变字 + 描边 */
  function artCss(i){
    var g=[ 'linear-gradient(92deg,#FF2D55,#FF9500,#FFD60A)',
            'linear-gradient(92deg,#00C6FF,#0072FF)',
            'linear-gradient(92deg,#8E2DE2,#FF0080)',
            'linear-gradient(92deg,#11998E,#38EF7D)',
            'linear-gradient(92deg,#F7971E,#FFD200)' ][i % 5];
    var st=[ '#D81B60','#0D47A1','#6A1B9A','#00695C','#B8860B' ][i % 5];
    return 'font-weight:900;font-size:1.55em;line-height:1.3;letter-spacing:1px;'
      + 'background-image:'+g+';-webkit-background-clip:text;background-clip:text;'
      + 'color:transparent;-webkit-text-stroke:1px '+st+';';
  }

  /* 按当前打字体格式造一个包裹元素 */
  function mkWrap(){
    var f=F(); var inner=null;
    function w(tag){ var e=document.createElement(tag); if(inner) e.appendChild(inner); inner=e; }
    if(f.b) w('b');
    if(f.i) w('i');
    if(f.u) w('u');
    if(f.s) w('s');
    var css='';
    if(f.size>0) css+='font-size:'+f.size+'px;';
    if(f.color) css+='color:'+f.color+';';
    if(f.bg) css+='background-color:'+f.bg+';';
    if(f.sup) css+='vertical-align:super;font-size:0.72em;';
    if(f.sub) css+='vertical-align:sub;font-size:0.72em;';
    if(f.art>=0) css+=artCss(f.art);
    if(css){
      var sp=document.createElement('span');
      sp.setAttribute('style', css);
      if(f.art>=0) sp.setAttribute('data-art', String(f.art));
      if(inner) sp.appendChild(inner);
      inner=sp;
    }
    return inner;
  }

  function caretAfter(el){
    try{
      var r=document.createRange(); r.setStartAfter(el); r.collapse(true);
      var s=window.getSelection(); s.removeAllRanges(); s.addRange(r);
    }catch(e){}
  }

  /* 把一段 Range 的内容包进格式元素；成功返回 true */
  function wrapRange(r, keepSelected){
    var el=mkWrap();
    if(!el) return false;
    try{ el.appendChild(r.extractContents()); r.insertNode(el); }
    catch(e){ return false; }
    if(keepSelected){
      try{
        var nr=document.createRange(); nr.selectNodeContents(el);
        var s=window.getSelection(); s.removeAllRanges(); s.addRange(nr);
      }catch(e){ caretAfter(el); }
    } else {
      caretAfter(el);
    }
    window.__rng=null;
    return true;
  }

  function target(){
    var s=sel();
    if(!s || s.rangeCount===0) return null;
    var r=s.getRangeAt(0);
    return { r:r, collapsed:r.collapsed };
  }

  /* 找光标前面 len 个字，用来包裹「刚打进去的文字」 */
  function backRange(len){
    var s=window.getSelection();
    if(!s || s.rangeCount===0) return null;
    var c=s.getRangeAt(0);
    if(!c.collapsed) return null;
    var endNode=c.startContainer, endOff=c.startOffset;
    var p=paper(); if(!p) return null;
    var nodes=[], walk=document.createTreeWalker(p, NodeFilter.SHOW_TEXT, null, false);
    while(walk.nextNode()) nodes.push(walk.currentNode);
    var idx=-1;
    for(var i=0;i<nodes.length;i++){ if(nodes[i]===endNode){ idx=i; break; } }
    if(idx<0) return null;
    var need=len, startNode=null, startOff=0, i2=idx;
    while(i2>=0){
      var avail=(i2===idx)?endOff:nodes[i2].nodeValue.length;
      if(avail>=need){ startNode=nodes[i2]; startOff=avail-need; break; }
      need-=avail; i2--;
    }
    if(!startNode) return null;
    try{
      var r=document.createRange();
      r.setStart(startNode,startOff);
      r.setEnd(endNode,endOff);
      return r;
    }catch(e){ return null; }
  }

  function wrapTyped(len){
    if(!anyFmt() || len<=0) return;
    var r=backRange(len);
    if(!r) return;
    wrapRange(r, false);
  }

  /* 打字监听：中文输入法走 compositionend，英文/数字走 input */
  var hooked=null;
  function hookInput(){
    var p=paper(); if(!p || hooked===p) return;
    hooked=p;
    p.addEventListener('input', function(e){
      if(!anyFmt()){ window.__rng=null; return; }
      if(e && e.isComposing) return;
      var t=(e && e.inputType) || '';
      if(t.indexOf('insert')!==0){ window.__rng=null; return; }
      var d=(e && e.data!=null) ? String(e.data) : '';
      window.__rng=null;
      if(d.length>0){
        var n=d.length;
        setTimeout(function(){ wrapTyped(n); }, 0);
      }
    });
    p.addEventListener('compositionend', function(e){
      if(!anyFmt()) return;
      var d=(e && e.data) ? String(e.data) : '';
      if(d.length>0){ setTimeout(function(){ wrapTyped(d.length); }, 20); }
    });
  }

  window.startEdit=function(){
    var p=paper(); if(!p) return 'no-paper';
    p.setAttribute('contenteditable','true');
    p.setAttribute('spellcheck','false');
    document.body.classList.add('editing');
    hookInput();
    try{ p.focus(); }catch(e){}
    hint('已进入编辑 · 当前格式：'+fmtLabel());
    return 'ok';
  };
  window.stopEdit=function(){
    var p=paper(); if(!p) return;
    p.removeAttribute('contenteditable');
    document.body.classList.remove('editing');
    window.__fmt={b:false,i:false,u:false,s:false,sup:false,sub:false,size:0,color:'',bg:'',art:-1};
  };

  /* 字符级开关：粗体/斜体/下划线/删除线/上标/下标 */
  window.fmtToggle=function(kind){
    var p=paper(); if(!p) return 'no-paper';
    var t=target();
    if(!t){ hint('先在文档里点一下，把光标放进去'); return 'no-sel'; }
    var f=F();
    var old=f[kind];
    f[kind]=!old;
    if(kind==='sup' && f.sup) f.sub=false;
    if(kind==='sub' && f.sub) f.sup=false;
    if(!t.collapsed){
      if(wrapRange(t.r, true)){
        hint(labelOf(kind)+(f[kind]?'：开':'：关')+' · 当前：'+fmtLabel());
        return 'ok';
      }
      f[kind]=old;
      hint('这段选区跨了表格或图片，换个位置再试');
      return 'fail';
    }
    try{ p.focus(); }catch(e){}
    hint(labelOf(kind)+(f[kind]?' 已开启':' 已关闭')+' · 接着打字就是这个样式 · 当前：'+fmtLabel());
    return 'caret';
  };

  window.fmtSize=function(px){
    var t=target(); if(!t){ hint('先在文档里点一下'); return 'no-sel'; }
    var f=F(); var old=f.size; f.size=px;
    if(!t.collapsed){
      if(wrapRange(t.r,true)){ hint('字号 '+(px>0?px+'px':'恢复默认')+' · 当前：'+fmtLabel()); return 'ok'; }
      f.size=old; hint('这段选区跨了表格/图片，换个位置再试'); return 'fail';
    }
    hint('字号 '+(px>0?px+'px':'恢复默认')+' · 接着打的字就是这个大小'); return 'caret';
  };

  window.fmtColor=function(c){
    var t=target(); if(!t){ hint('先在文档里点一下'); return 'no-sel'; }
    var f=F(); var old=f.color; f.color=c||'';
    if(!t.collapsed){
      if(wrapRange(t.r,true)){ hint('字色已改 · 当前：'+fmtLabel()); return 'ok'; }
      f.color=old; hint('这段选区跨了表格/图片，换个位置再试'); return 'fail';
    }
    hint('字色：'+(c||'默认')+' · 接着打的字就是这个颜色'); return 'caret';
  };

  window.fmtBg=function(c){
    var t=target(); if(!t){ hint('先在文档里点一下'); return 'no-sel'; }
    var f=F(); var old=f.bg; f.bg=c||'';
    if(!t.collapsed){
      if(wrapRange(t.r,true)){ hint('高亮已改 · 当前：'+fmtLabel()); return 'ok'; }
      f.bg=old; hint('这段选区跨了表格/图片，换个位置再试'); return 'fail';
    }
    hint('高亮：'+(c||'关')+' · 接着打的字就是这个底色'); return 'caret';
  };

  window.clearFmt=function(){
    window.__fmt={b:false,i:false,u:false,s:false,sup:false,sub:false,size:0,color:'',bg:'',art:-1};
    var t=target(); if(!t){ hint('格式已全部关闭'); return 'ok'; }
    if(t.collapsed){ hint('格式已全部关闭 · 接着打的字是普通正文'); return 'ok'; }
    var txt='';
    try{ txt=t.r.toString(); }catch(e){ txt=''; }
    try{
      t.r.deleteContents();
      var node=document.createTextNode(txt);
      t.r.insertNode(node);
      var nr=document.createRange(); nr.setStartAfter(node); nr.collapse(true);
      var s=window.getSelection(); s.removeAllRanges(); s.addRange(nr);
    }catch(e){}
    window.__rng=null;
    hint('已清除这段文字的样式');
    return 'ok';
  };

  /* 艺术字：有选区就就地美化，没有就插入一段新艺术字 */
  window.wordArt=function(text, art){
    var p=paper(); if(!p) return 'no-paper';
    var idx=parseInt(art,10); if(isNaN(idx)) idx=0;
    var t=target();
    if(t && !t.collapsed){
      var f=F(); var old=f.art; f.art=idx;
      if(wrapRange(t.r,true)){ hint('已变成艺术字样式 '+ (idx+1)); return 'ok'; }
      f.art=old;
    }
    var el=document.createElement('span');
    el.setAttribute('data-art', String(idx));
    el.setAttribute('style', artCss(idx));
    el.textContent=(text && text.length) ? text : '艺术字';
    if(t){
      try{ t.r.deleteContents(); t.r.insertNode(el); }
      catch(e){ p.appendChild(el); }
    } else {
      p.appendChild(el);
    }
    caretAfter(el);
    window.__rng=null;
    hint('艺术字已插入 · 点进去可以直接改字');
    return 'ok';
  };

  /* 兼容老调用：任意 css 包裹（图片/兼容用），仍保留 */
  window.wrapStyle=function(css,name){
    var t=target(); if(!t){ hint('先在文档里点一下'); return 'no-sel'; }
    if(t.collapsed){ hint('先选中要改的文字，再点「'+(name||'这个')+'」'); return 'collapsed'; }
    var el=document.createElement('span');
    el.setAttribute('style',css);
    try{ el.appendChild(t.r.extractContents()); t.r.insertNode(el); }
    catch(e){ hint('这段选区跨了表格/图片，换个位置再试'); return 'fail'; }
    try{
      var nr=document.createRange(); nr.selectNodeContents(el);
      var s=window.getSelection(); s.removeAllRanges(); s.addRange(nr);
    }catch(e){}
    window.__rng=null;
    return 'ok';
  };

  /* 对齐 */
  window.alignBlocks=function(v){
    var t=target(); if(!t){ hint('先在文档里点一下'); return 'no-sel'; }
    var p=paper();
    var list=p.querySelectorAll('p,div,h1,h2,h3,h4,h5,h6,li,td,th,blockquote');
    var n=0;
    for(var i=0;i<list.length;i++){
      var el=list[i];
      try{ if(t.r.intersectsNode && t.r.intersectsNode(el)){ el.style.textAlign=v; n++; } }catch(e){}
    }
    if(n===0){
      var n2=t.r.startContainer, b=null;
      while(n2 && n2!==p){
        if(n2.nodeType===1 && /^(P|DIV|H1|H2|H3|H4|H5|H6|LI|TD|TH|BLOCKQUOTE)(?![A-Z])/.test(n2.tagName)){ b=n2; break; }
        n2=n2.parentNode;
      }
      if(b){ b.style.textAlign=v; n=1; }
    }
    hint(n>0 ? ('已设为'+({left:'左对齐',center:'居中',right:'右对齐',justify:'两端对齐'})[v]) : '这一行不能调对齐');
    return n>0?'ok':'fail';
  };

  /* 块级：正文/标题/引用 */
  window.setBlock=function(tag){
    var t=target(); if(!t){ hint('先在文档里点一下'); return 'no-sel'; }
    var p=paper();
    var node=t.r.startContainer, b=null;
    while(node && node!==p){
      if(node.nodeType===1 && /^(P|DIV|H1|H2|H3|H4|H5|H6|LI|BLOCKQUOTE|PRE|TD|TH)(?![A-Z])/.test(node.tagName)){ b=node; break; }
      node=node.parentNode;
    }
    if(!b || b===p){ hint('这一行不能改成该格式'); return 'fail'; }
    if(b.tagName.toLowerCase()===tag.toLowerCase()) return 'ok';
    if(b.tagName==='TD'||b.tagName==='TH'){
      var inner=document.createElement(tag);
      inner.innerHTML=b.innerHTML;
      b.innerHTML='';
      b.appendChild(inner);
      hint('表格单元格里的这一段已改成 '+tag.toUpperCase());
      return 'ok';
    }
    var n=document.createElement(tag);
    n.innerHTML=b.innerHTML;
    if(b.style && b.style.textAlign) n.style.textAlign=b.style.textAlign;
    b.parentNode.replaceChild(n,b);
    try{
      var r=document.createRange(); r.selectNodeContents(n); r.collapse(true);
      var s=window.getSelection(); s.removeAllRanges(); s.addRange(r);
    }catch(e){}
    window.__rng=null;
    hint('已改为 '+({p:'正文',h1:'标题1',h2:'标题2',h3:'标题3',blockquote:'引用'})[tag]);
    return 'ok';
  };

  /* 列表 / 缩进 / 撤销 / 复制等，交给浏览器命令（此时页面已拿到焦点） */
  window.applyCmd=function(cmd,val){
    var s=sel(); if(!s || s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    try{ document.execCommand('styleWithCSS', false, true); }catch(e){}
    var ok=false;
    try{ ok=document.execCommand(cmd, false, (val===undefined?null:val)); }catch(e){ ok=false; }
    window.__rng=null;
    if(!ok) hint('这一步在当前位置用不了，先把光标放进正文或选中一段文字');
    return ok?'ok':'fail';
  };

  window.insertTable=function(rows,cols){
    var s=sel(); if(!s || s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    var html='<table>';
    for(var r=0;r<rows;r++){ html+='<tr>'; for(var c=0;c<cols;c++){ html+='<td>&nbsp;</td>'; } html+='</tr>'; }
    html+='</table><p><br></p>';
    var ok=false;
    try{ ok=document.execCommand('insertHTML', false, html); }catch(e){ ok=false; }
    if(!ok){ hint('当前位置插不了表格，先把光标放到正文里'); return 'fail'; }
    window.__rng=null; hint('已插入 '+rows+'×'+cols+' 表格');
    return 'ok';
  };

  window.insertLink=function(url,text){
    var t=target(); if(!t){ hint('先在文档里点一下'); return 'no-sel'; }
    if(t.collapsed){
      var el=document.createElement('a');
      el.setAttribute('href',url);
      el.textContent=(text && text.length) ? text : url;
      el.setAttribute('style','color:#1E88E5;text-decoration:underline');
      t.r.insertNode(el);
      caretAfter(el);
      window.__rng=null;
      hint('链接已插入');
      return 'ok';
    }
    var ok=false;
    try{ ok=document.execCommand('createLink', false, url); }catch(e){ ok=false; }
    if(!ok){
      var a=document.createElement('a');
      a.setAttribute('href',url);
      try{ a.appendChild(t.r.extractContents()); t.r.insertNode(a); ok=true; }catch(e2){}
    }
    window.__rng=null;
    hint(ok?'链接已加上':'当前位置加不了链接');
    return ok?'ok':'fail';
  };

  window.insertImage=function(dataUrl){
    var s=sel(); if(!s || s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    try{
      var img=document.createElement('img');
      img.setAttribute('src',dataUrl);
      img.setAttribute('style','max-width:100%;height:auto;display:block;margin:8px 0');
      var p=document.createElement('p');
      p.appendChild(document.createElement('br'));
      s.getRangeAt(0).insertNode(img);
      img.parentNode.insertBefore(p, img.nextSibling);
      window.__rng=null;
      hint('图片已插入');
      return 'ok';
    }catch(e){ hint('图片太大或位置不对，插不进去'); return 'fail'; }
  };

  window.insertHR=function(){
    var s=sel(); if(!s || s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    try{
      var hr=document.createElement('hr');
      hr.setAttribute('style','border:none;border-top:1px solid #BFC7D2;margin:14px 0');
      s.getRangeAt(0).insertNode(hr);
      window.__rng=null;
      hint('分割线已插入');
      return 'ok';
    }catch(e){ hint('当前位置插不了分割线'); return 'fail'; }
  };

  window.insertDate=function(txt){
    var s=sel(); if(!s || s.rangeCount===0){ hint('先在文档里点一下'); return 'no-sel'; }
    if(anyFmt()){
      var r=s.getRangeAt(0);
      if(r.collapsed){
        var el=mkWrap();
        if(el){
          el.textContent=txt;
          try{ r.insertNode(el); caretAfter(el); window.__rng=null; hint('日期已插入'); return 'ok'; }catch(e){}
        }
      }
    }
    try{
      var node=document.createTextNode(txt);
      s.getRangeAt(0).insertNode(node);
      var nr=document.createRange(); nr.setStartAfter(node); nr.collapse(true);
      s.removeAllRanges(); s.addRange(nr); window.__rng=null;
      hint('日期已插入');
      return 'ok';
    }catch(e){ hint('当前位置插不了字'); return 'fail'; }
  };

  window.replaceAll=function(find,repl){
    if(!find) return 0;
    var p=paper(); if(!p) return 0;
    var n=0, nodes=[], walk=document.createTreeWalker(p, NodeFilter.SHOW_TEXT, null, false);
    while(walk.nextNode()) nodes.push(walk.currentNode);
    for(var i=0;i<nodes.length;i++){
      var t=nodes[i].nodeValue;
      if(t && t.indexOf(find)>=0){ n+=t.split(find).length-1; nodes[i].nodeValue=t.split(find).join(repl); }
    }
    hint(n>0 ? ('已替换 '+n+' 处') : '没找到要替换的文字');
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

  window.focusPaper=function(){ var p=paper(); if(p){ try{ p.focus(); }catch(e){} } };
})();
"""
