(() => {
    const table = document.querySelector('table');
    if (!table) return;
    const frame = document.createElement('div');
    table.before(frame);
    frame.style.overflow = 'hidden';
    frame.append(table);
    let width = table.offsetWidth, height = table.offsetHeight;
    let scale = 1, fitted = false, pinch = null;
    function fitScale() {
        return Math.min(1, document.documentElement.clientWidth / width);
    }
    function apply(value, x = innerWidth / 2, y = innerHeight / 2, dx = 0, dy = 0) {
        const next = Math.min(4, Math.max(Math.min(.1, fitScale()), value));
        const ratio = next / scale;
        const left = (scrollX + x - dx) * ratio - x;
        const top = (scrollY + y - dy) * ratio - y;
        scale = next;
        frame.style.width = Math.ceil(width * scale) + 'px';
        frame.style.height = Math.ceil(height * scale) + 'px';
        table.style.transform = 'scale(' + scale + ')';
        scrollTo(fitted ? 0 : left, Math.max(0, top));
        if(pinned)pin();
        document.title = 'grid:' + scale;
    }
    window.gridZoom = factor => {
        fitted = !factor;
        apply(fitted ? fitScale() : scale * factor, Math.min(innerWidth, width * scale) / 2, innerHeight / 2);
    };
    window.addEventListener('resize', () => { if (fitted) apply(fitScale()); });
    function points(touches) {
        const [a,b] = touches;
        return {x:(a.clientX+b.clientX)/2, y:(a.clientY+b.clientY)/2,
            distance:Math.max(1, Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY))};
    }
    document.addEventListener('touchstart', e => {
        if (e.touches.length !== 2) return;
        e.preventDefault();
        pinch = points(e.touches);
    }, {passive:false});
    document.addEventListener('touchmove', e => {
        if (!pinch || e.touches.length !== 2) return;
        e.preventDefault();
        const p = points(e.touches);
        fitted = false;
        apply(scale * p.distance / pinch.distance, p.x, p.y, p.x-pinch.x, p.y-pinch.y);
        pinch = p;
    }, {passive:false});
    for (const event of ['touchend','touchcancel']) document.addEventListener(event, () => pinch = null);
    const body = table.tBodies[0];
    window.filterRows = query => {
        const term = query.toLowerCase();
        for (const row of Array.from(body.rows).slice(1)) row.hidden = !row.textContent.toLowerCase().includes(term);
        width = table.offsetWidth; height = table.offsetHeight;
        apply(fitted ? fitScale() : scale); scrollTo(0,0);
    };
    window.copyRange = range => {
        const parts = /^([A-Z]{1,3})([1-9]\d*):([A-Z]{1,3})([1-9]\d*)$/.exec(range.trim().toUpperCase());
        if (!parts) return null;
        const col = letters => [...letters].reduce((n,c)=>n*26+c.charCodeAt(0)-64,0)-1;
        const left=col(parts[1]), right=col(parts[3]), top=Number(parts[2])-1, end=Number(parts[4])-1;
        if(left>right || right>=256 || top>end || end>=body.rows.length || (end-top+1)*(right-left+1)>10000)return null;
        const output=[];
        for(let i=top;i<=end;i++){
            const row=body.rows[i];
            if(row.hidden)continue;
            const values=[];
            for(let j=left;j<=right;j++)values.push(row.cells[j]?.textContent || '');
            output.push(values.join('\t'));
        }
        return output.join('\n');
    };
    window.sortRows = (col,order) => {
        if(col<0 || col>=table.rows[0].cells.length)return;
        const key = row => row.cells[col]?.textContent || "";
        const collator = new Intl.Collator(undefined,{numeric:true});
        const rows=Array.from(body.rows).slice(1);
        rows.sort((a,b)=>order*collator.compare(key(a),key(b)));
        rows.forEach(row=>body.append(row));scrollTo(0,0);
    };
    table.addEventListener("click",e=>{
        const cell=e.target.closest("td");if(!cell)return;
        const selection=getSelection(),range=document.createRange();
        range.selectNodeContents(cell);selection.removeAllRanges();selection.addRange(range);
        document.title="cell:"+cell.cellIndex+":"+cell.parentNode.rowIndex+":"+Date.now();
    });
    let pinned = false;
    function pin(){
        const row=table.rows[0];
        if(!row)return;
        row.style.position='relative';
        row.style.zIndex=2;
        row.style.transform='translateY('+(pinned?scrollY/scale:0)+'px)';
        table.style.setProperty('--pinned', (pinned?scrollX/scale:0)+'px');
    }
    window.freeze = () => {
        pinned=!pinned;
        table.classList.toggle('freeze',pinned);
        pin();
    };
    window.addEventListener('scroll',()=>{if(pinned)pin()});
    window.restoreZoom = value => apply(value,0,0);
    apply(1);
})();
