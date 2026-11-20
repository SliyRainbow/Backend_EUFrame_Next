"""Translate WordPress presentation markup at extraction time, before native sanitization."""
from html import escape, unescape
from html.parser import HTMLParser
import re
from urllib.parse import urlsplit

from lxml import etree, html

SHORTCODE = re.compile(
    r'\[(/?)(hidecontent|collapse|spoiler|video|url|code)(?=\s|/|\])'
    r'((?:[^"\]\']|"[^"]*"|\'[^\']*\')*)\]', re.I)
ATTRIBUTE = re.compile(r'([\w-]+)\s*=\s*(?:"([^"]*)"|\'([^\']*)\')')
EXPORT_NOTICE = re.compile(r'(?:={4,}\s*)?导出自\s*fimtale\.com(?:[，,]\s*全书至此完毕[。.]?)?', re.I)
OLD_PROMPT = re.compile(r'^(?:此处内容(?:登录后可见|在本作品下发表评论后可见|需要有效通行证|暂不可查看)|由于存档的特殊性，存档需要登录后才能下载)[。.]?$')
IMAGE_HEADINGS = {'图片', '游戏图片', '游戏截图', '截图', '游戏画面', '宣传图片', 'screenshots'}
HEADING = re.compile(r'h[1-6]')


def web_url(value):
    """Accept absolute HTTP(S) sources and same-origin paths for native media references."""
    value = (value or '').strip()
    if value.startswith('//'):
        value = 'https:' + value
    try:
        parsed = urlsplit(value)
        if parsed.username or parsed.password or '\\' in value or any(ord(c) < 32 for c in value):
            return ''
        if parsed.scheme in {'http', 'https'} and parsed.hostname:
            return value
        if not parsed.netloc and not parsed.scheme and value.startswith('/'):
            return value
    except ValueError:
        pass
    return ''


def inner_html(element):
    return escape(element.text or '', quote=False) + ''.join(
        html.tostring(child, encoding='unicode', method='html') for child in element)


class Shortcodes(HTMLParser):
    """Translate shortcode tokens in text nodes. Preserve examples in code and pre."""
    def __init__(self, references, counts):
        super().__init__(convert_charrefs=False)
        self.output = []
        self.literal_depth = 0
        self.references = references
        self.counts = counts

    def handle_starttag(self, tag, attrs):
        self.output.append(self.get_starttag_text())
        self.literal_depth += tag in {'pre', 'code'}

    def handle_endtag(self, tag):
        self.output.append(f'</{tag}>')
        if tag in {'pre', 'code'}:
            self.literal_depth = max(0, self.literal_depth - 1)

    def handle_entityref(self, name):
        self.output.append(f'&{name};')

    def handle_charref(self, name):
        self.output.append(f'&#{name};')

    def handle_data(self, data):
        if self.literal_depth:
            self.output.append(data)
            return
        self.output.append(SHORTCODE.sub(self.replace, EXPORT_NOTICE.sub('', data)))

    def replace(self, match):
        closing, name, attributes = match.groups()
        name = name.lower()
        values = {key.lower(): unescape(first or second)
                  for key, first, second in ATTRIBUTE.findall(attributes)}
        permitted = {'hidecontent': {'type', 'desc'}, 'collapse': {'title'}, 'video': {'mp4', 'webm', 'src', 'poster', 'width', 'height'}}
        # Bracketed song titles and attribution such as [CODE PHANTOM] are authored text.
        if ATTRIBUTE.sub('', attributes).strip(' /') or set(values) - permitted.get(name, set()) or (closing and values):
            return match[0]
        self.counts['shortcode_' + name] += 1
        if name == 'collapse':
            title = values.get('title') or '展开'
            return '</div></details>' if closing else f'<details><summary>{escape(title)}</summary><div data-details-body="">'
        if name == 'spoiler':
            return '</span>' if closing else '<span data-spoiler="">'
        if name == 'url':
            return '</a>' if closing else '<a data-wp-text-link="">'
        if name == 'code':
            return '</code>' if closing else '<code>'
        if name == 'video' and not closing:
            for key in ('mp4', 'webm', 'src'):
                url = web_url(values.get(key))
                if url:
                    self.references.append({'kind': 'video', 'url': url})
        return ''


def remove_gallery_repetitions(root, selected_ids, asset_id):
    """Only remove whole, explicitly titled screenshot sections made of verified gallery images."""
    removed = 0
    if not selected_ids:
        return removed
    for heading in list(root.iter()):
        if not isinstance(heading.tag, str) or not HEADING.fullmatch(heading.tag):
            continue
        if heading.text_content().strip(' \t\r\n：:').casefold() not in IMAGE_HEADINGS or (heading.tail or '').strip():
            continue
        section = []
        for sibling in heading.itersiblings():
            if isinstance(sibling.tag, str) and HEADING.fullmatch(sibling.tag):
                break
            section.append(sibling)
        images = [image for node in section for image in node.iter('img')]
        if not images or any(asset_id(image) not in selected_ids for image in images):
            continue
        if any(''.join(node.itertext()).strip() or (node.tail or '').strip() for node in section):
            continue
        if any(e.tag not in {'img', 'p', 'div', 'span', 'br', 'figure', 'a'} for n in section for e in n.iter()):
            continue
        # An independent hyperlink or a caption may carry information outside the gallery.
        links = [e for n in section for e in n.iter('a') if e.get('href')]
        if any(not any(web_url(link.get('href')) == web_url(img.get('src')) for img in link.iter('img'))
               for link in links):
            continue
        for node in section:
            node.drop_tree()
        heading.drop_tree()
        removed += len(images)
    return removed


def prepare_markup(value, selected_ids, asset_id, counts):
    if not value.strip():
        return '', []
    if '\x00' in value:
        raise ValueError('Invalid NUL in source body')
    references = []
    if not re.search(r'</?[A-Za-z][\w:-]*(?:\s|/?>)', value):
        paragraphs = re.split(r'\n\s*\n', value.replace('\r\n', '\n'))
        value = ''.join('<p>' + '<br>'.join(escape(unescape(line), quote=False) for line in para.split('\n')) + '</p>' for para in paragraphs)
    root = html.fragment_fromstring(value, create_parent='div', parser=html.HTMLParser(remove_comments=True))
    for cell in root.xpath('.//td|.//th'):
        cell.tag = 'p'
    for node in root.xpath('.//script|.//style|.//object|.//template|.//noscript'):
        node.drop_tree()
    refs_seen = set()
    for node in list(root.iterdescendants()):
        if not isinstance(node.tag, str) or root not in node.iterancestors():
            continue
        classes = set(node.get('class', '').split())
        if node.tag in {'pre', 'code'} or any(a.tag in {'pre', 'code'} for a in node.iterancestors()):
            continue
        if 'file-download-box' in classes:
            ids = node.xpath('.//*[@data-download-file]/@data-download-file')
            links = [web_url(s) for s in node.xpath('.//a/@href')]
            labels = node.xpath('.//*[contains(concat(" ",normalize-space(@class)," ")," file-download-name ")]')
            label = labels[0].text_content().strip() if labels else ''
            notes = node.xpath('.//*[contains(concat(" ",normalize-space(@class)," ")," file-download-desc ")]')
            description = ' '.join(' '.join(n.text_content().split()) for n in notes).strip()
            details = {'label': label}
            if description:
                details['description'] = description
            for raw in ids:
                if raw.isdecimal():
                    references.append({'kind': 'download', 'attachment_id': int(raw), **details})
            references.extend({'kind': 'download', 'url': url, **details} for url in links if url)
            if any(x.isdecimal() for x in ids) or any(links):
                node.drop_tree()
                counts['download_widgets'] += 1
                continue
        if node.tag == 'iframe' or 'new-dplayer' in classes:
            url = web_url(node.get('src') or node.get('video-url') or node.get('data-video-url'))
            if url:
                references.append({'kind': 'embed', 'url': url})
                link = etree.Element('a', href=url)
                link.text = node.get('title') or url
                link.tail = node.tail
                node.getparent().replace(node, link)
            elif node.tag == 'iframe':
                node.drop_tree()
            continue
        if node.tag == 'img':
            source = next((web_url(node.get(k)) for k in ('data-full-url', 'data-original', 'data-src', 'src') if web_url(node.get(k))), '')
            if source:
                node.set('src', source)
            ident = asset_id(node)
            if ident is not None and ident not in refs_seen:
                references.append({'kind': 'illustration', 'attachment_id': ident})
                refs_seen.add(ident)
        if 'quote-mce' in classes:
            node.tag = 'blockquote'
        if node.get('data-hide-locked') is not None and OLD_PROMPT.fullmatch(node.text_content().strip()):
            node.drop_tree()
            continue
        for key in ('data-hide', 'data-hide-locked'):
            node.attrib.pop(key, None)
        if node.tag == 'p' and OLD_PROMPT.fullmatch(node.text_content().strip()) and not node.xpath('.//img|.//a'):
            node.drop_tree()
    counts['gallery_image_repetitions'] += remove_gallery_repetitions(root, selected_ids, asset_id)
    parser = Shortcodes(references, counts)
    parser.feed(inner_html(root))
    parser.close()
    translated = ''.join(parser.output)
    if 'data-wp-text-link' in translated:
        fragment = html.fragment_fromstring(translated, create_parent='div')
        for link in fragment.xpath('.//a[@data-wp-text-link]'):
            url = web_url(link.text_content())
            if url:
                link.attrib.clear()
                link.set('href', url)
            else:
                link.drop_tag()
        translated = inner_html(fragment)
    return translated, references
