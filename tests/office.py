import contextlib
import functools
import http.server
import threading
from pathlib import Path
from playwright.sync_api import sync_playwright

assets=Path('app/src/main/assets').resolve()
fixture=Path('app/src/test/resources').resolve()

class Handler(http.server.SimpleHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith('/office/transition/'):
            self.send_response(200)
            self.end_headers()
            self.wfile.write(b'wipe-l')
        elif self.path == '/office/document':
            body=(fixture/self.server.document).read_bytes()
            self.send_response(200)
            self.send_header('Content-Type','application/octet-stream')
            self.end_headers()
            self.wfile.write(body)
        else:
            super().do_GET()
    def log_message(self, *args):
        pass

with http.server.ThreadingHTTPServer(('127.0.0.1', 0), functools.partial(Handler, directory=assets)) as host:
    threading.Thread(target=host.serve_forever, daemon=True).start()
    with sync_playwright() as api:
        browser=api.chromium.launch(executable_path='/usr/bin/chromium', args=['--no-sandbox'])
        for kind, name, first, second in [
          ('word','formatted-word.docx','Folio Word Layout','Folio Word Page Two'),
          ('slides','formatted-slides.pptx','Folio Slide 1','Folio Slide 2'),
        ]:
            host.document=name
            page=browser.new_page(viewport={'width':412,'height':730}, is_mobile=True, has_touch=True)
            page.on('console',lambda msg: print('browser', msg.type, msg.text) if msg.type=='error' else None)
            page.on('pageerror',lambda exc: print('pageerror', exc))
            page.goto(f'http://127.0.0.1:{host.server_port}/office/viewer.html?format={kind}&page=0')
            page.wait_for_function("() => document.title.startsWith('folio:')")
            assert page.title() == 'folio:0:2', page.title()
            assert page.locator("#surface").get_by_text(first, exact=True).is_visible()
            assert page.evaluate('document.documentElement.scrollWidth === innerWidth')
            assert page.locator('#surface img, #surface image').count() > 0
            if kind == 'word':
                assert page.get_by_role('cell', name='42', exact=True).is_visible()
                assert page.get_by_text('bold blue type',exact=True).evaluate("e => getComputedStyle(e).color") == 'rgb(36, 87, 197)'
            else:
                assert page.locator('#deck').evaluate("e => e.outerHTML.includes('#172d57') || e.outerHTML.includes('rgb(23, 45, 87)')")
            if kind=='slides':
                assert page.evaluate('window.toggleStrip()')
                page.wait_for_selector('[data-pptx-thumbnail]',timeout=5000)
                page.get_by_label('Slide 2',exact=True).click()
                page.wait_for_function("document.title==='folio:1:2'",timeout=3000)
                page.evaluate('window.toggleStrip()')
                print('PASS thumbnail navigation')
            else:
                assert len(page.evaluate('folioContents()'))==2
                page.emulate_media(media="print")
                assert page.get_by_text(second,exact=True).is_visible()
                page.emulate_media(media="screen")
                page.evaluate('window.folioGoToPage(1)')
                print('PASS contents and all pages visible for printing')
            page.wait_for_function("() => document.title === 'folio:1:2'")
            assert page.locator("#surface").get_by_text(second, exact=True).is_visible()
            assert not page.locator("#surface").get_by_text(first, exact=True).is_visible()
            page.goto(f'http://127.0.0.1:{host.server_port}/office/viewer.html?format={kind}&page=1')
            page.wait_for_function("() => document.title === 'folio:1:2'")
            assert page.locator("#surface").get_by_text(second, exact=True).is_visible()
            print(f'PASS {kind} formatting, embedded image, navigation, and position restore')
            page.close()
        browser.close()
    host.shutdown()
