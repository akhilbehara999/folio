"""Exercise the actual PDF layout with synthetic mixed-size pages in mobile Chromium."""
from pathlib import Path
import fitz
from playwright.sync_api import sync_playwright

source=Path('app/src/main/java/dev/folio/reader/MainActivity.java').read_text()
template=source.split('String html="""')[1].split('"""+start')[0]
body=''.join(f"<section style='padding-top:{r}%'><img></section>" for r in [145,125,75,140,45])
html=template.replace('"""+body+"""',body)+'0);</script>'
with sync_playwright() as api:
    browser=api.chromium.launch(executable_path='/usr/bin/chromium',args=['--no-sandbox'])
    p=browser.new_page(viewport={'width':360,'height':630},is_mobile=True,has_touch=True)
    assert 'reader.loadUrl(PDF_HOME)' in source
    assert 'reader.loadDataWithBaseURL(' not in source
    document=fitz.open()
    for n in range(5):
        document.new_page().insert_text((20,32),f"Folio PDF page {n+1}")
    pdf=fitz.open(stream=document.tobytes(),filetype='pdf')
    def serve(route):
        path=route.request.url.split('folio.invalid')[1]
        if path=='/pdf/viewer.html':
            route.fulfill(content_type='text/html',body=html)
        elif path.startswith('/page/'):
            index=int(path.split('/')[-1])
            route.fulfill(content_type='image/jpeg',body=pdf[index].get_pixmap().tobytes('jpeg'))
        else: route.abort()
    p.route('https://folio.invalid/**',serve)
    p.goto('https://folio.invalid/pdf/viewer.html')
    p.wait_for_function('document.images[0].naturalWidth>0',timeout=3000)
    print('PASS viewer and PDF page resource loads')
    assert p.title()=='page-0'
    p.evaluate('scrollBy(0,530)')
    p.wait_for_function("document.title=='page-1'",timeout=2000)
    p.evaluate('jump(4)')
    assert p.title()=='page-4'
    p.evaluate('jump(3)')
    assert p.title()=='page-3'
    p.set_viewport_size({'width':750,'height':340})
    p.wait_for_timeout(250)
    p.evaluate('fit(true)')
    assert p.title()=='page-3'
    assert p.locator('section').nth(3).bounding_box()['height']<=341
    p.evaluate('fit(false);jump(4)')
    assert p.title()=='page-4'
    assert p.evaluate('document.documentElement.scrollWidth==innerWidth')
    print('PASS vertical flow, jumps, page tracking, fit and rotation')
    p.evaluate('jump(0);ink("highlight")')
    p.mouse.move(30,50)
    p.mouse.down()
    p.mouse.move(200,60,steps=10)
    p.mouse.up()
    assert p.locator("polyline").count()==1
    p.evaluate('undo()')
    assert p.locator("polyline").count()==0
    print('PASS PDF markup and undo')
    browser.close()
