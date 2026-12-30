from playwright.sync_api import sync_playwright
from pathlib import Path
root=Path('app/src/main')
html=(root/'java/dev/folio/reader/MainActivity.java').read_text().split('web.loadDataWithBaseURL(null, """')[1].split('"""')[0]
script=(root/'res/raw/grid.js').read_text()
with sync_playwright() as api:
 b=api.chromium.launch(executable_path='/usr/bin/chromium',args=['--no-sandbox'])
 p=b.new_page(viewport={'width':360,'height':620},is_mobile=True,has_touch=True)
 p.set_content(html+'<body class=grid><table>'+('<tr>'+'<td>2026000123456789</td>'*10+'</tr>')*80+'</table></body>')
 p.evaluate(script)
 def stat():
  print(p.evaluate('[document.title, innerWidth,document.documentElement.scrollWidth,document.querySelector("table").getBoundingClientRect().width,scrollX]'))
 stat()
 p.evaluate('gridZoom(.8)')
 assert p.title()=='grid:0.8'
 p.evaluate('gridZoom(0)')
 stat()
 assert p.evaluate('document.documentElement.scrollWidth<=innerWidth+1')
 p.set_viewport_size({'width':740,'height':310})
 p.wait_for_timeout(200)
 stat()
 assert p.evaluate('Math.abs(innerWidth-document.querySelector("table").getBoundingClientRect().width)<2')
 c=p.context.new_cdp_session(p)
 def pinch(a,d):
  for i in range(9):
   r=a+(d-a)*i/8
   c.send('Input.dispatchTouchEvent',{'type':'touchMove' if i else 'touchStart','touchPoints':[{'x':350+j*r,'y':150,'id':j+2} for j in [-1,1]]})
  c.send('Input.dispatchTouchEvent',{'type':'touchEnd','touchPoints':[]})
  stat()
 before=float(p.title()[5:])
 pinch(50,125)
 assert float(p.title()[5:])>before*2
 pinch(125,50)
 assert abs(float(p.title()[5:])-before)<.03
 print('PASS spreadsheet pinch in/out, fit and rotation')
 p.evaluate('gridZoom(2);freeze();scrollTo(350,350)')
 p.wait_for_timeout(120)
 assert abs(p.locator("td").first.bounding_box()['y'])<3
 p.evaluate('freeze();filterRows("not-found")')
 assert p.locator('tr:visible').count()==1
 p.evaluate('filterRows("");sortRows(0,1)')
 assert p.locator('tr:visible').count()==80
 print('PASS frozen header, filter and reset')
 assert p.evaluate("copyRange('A1:B2')") == ('2026000123456789\t2026000123456789\n'*2).strip()
 assert p.evaluate("copyRange('Z1:A10')") is None
 print('PASS range copying')
