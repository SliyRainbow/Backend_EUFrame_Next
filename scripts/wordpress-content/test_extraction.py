"""Regression tests for source identity, shortcode translation and attachment metadata."""
from collections import Counter
import unittest

from lxml import html

from extract import attachment_index
from game_packages import package_fields
from mysql_dump import insert_rows
from wordpress_markup import prepare_markup


class WordPressContentTest(unittest.TestCase):
    def setUp(self):
        images = [
            {'ID': '11', 'post_type': 'attachment', 'post_mime_type': 'image/png', 'guid': 'https://one.example/Shot.png?id=1'},
            {'ID': '12', 'post_type': 'attachment', 'post_mime_type': 'image/png', 'guid': 'https://two.example/Shot.png?id=1'}
        ]
        self.identify, _, _ = attachment_index(images, {})

    def clean(self, value):
        markup, refs = prepare_markup(value, {11}, self.identify, Counter())
        return html.fragment_fromstring(markup, create_parent='div'), refs

    def test_removes_only_an_entire_verified_gallery_section(self):
        url = 'https://one.example/Shot.png?id=1'
        block = '<h2>截图</h2><p><img src="' + url + '"></p>'
        root, _ = self.clean('<p>作者说明</p>' + block + '<h2>操作步骤</h2><p><img src="' + url + '"></p>')
        self.assertEqual(root.xpath('.//h2/text()'), ['操作步骤'])
        self.assertEqual(root.xpath('.//img/@src'), [url])
        for other in ['https://two.example/Shot.png?id=1', url.replace('Shot', 'shot'), url.replace('id=1', 'id=2')]:
            root, _ = self.clean(block.replace(url, other))
            self.assertEqual(root.xpath('.//img/@src'), [other])
        for example in [block.replace('<img', '<img data-edit-file-id="12"'), block.replace('</p>', '作者图注</p>')]:
            root, _ = self.clean(example)
            self.assertEqual(len(root.xpath('.//img')), 1)

    def test_converts_known_plugin_controls_without_consuming_author_text(self):
        root, refs = self.clean('<div>[hidecontent type="reply"]译者 [Bilibili UID123] [CODE PHANTOM][/hidecontent]</div>'
                                '<p>[spoiler]结局[/spoiler]</p><pre>[hidecontent]</pre>'
                                '<div class="file-download-box"><a data-download-file="42">下载</a></div>'
                                '<p>[url]https://example.org/source[/url]</p>')
        self.assertIn('译者 [Bilibili UID123] [CODE PHANTOM]', root.text_content())
        self.assertEqual(root.xpath('.//pre/text()'), ['[hidecontent]'])
        self.assertEqual(root.xpath('.//span[@data-spoiler]/text()'), ['结局'])
        self.assertEqual(root.xpath('.//a/@href'), ['https://example.org/source'])
        self.assertEqual(refs, [{'kind': 'download', 'attachment_id': 42, 'label': ''}])

    def test_game_files_keep_the_storage_url_and_normalize_only_display_metadata(self):
        url = 'https://cdn.example/old/20240801152010999-20240710165440555-Game-Win64.zip'
        self.assertEqual(package_fields({'guid': url}), {'file_name': 'Game-Win64.zip', 'platform': 'WINDOWS', 'architecture': 'X64'})
        self.assertEqual(package_fields({'guid': 'https://windows.example/2024-edition.zip'})['platform'], 'OTHER')

    def test_mysql_quoted_values_do_not_split_at_sql_punctuation(self):
        rows = list(insert_rows("INSERT INTO test VALUES (1,'part,),;''two',NULL),(2,'next',3);"))
        self.assertEqual(rows, [['1', "part,),;'two", None], ['2', 'next', '3']])


if __name__ == '__main__':
    unittest.main()
