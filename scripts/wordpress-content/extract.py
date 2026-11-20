"""Extract native editorial content from a WordPress dump into a new private directory."""
import argparse
import base64
from collections import Counter, defaultdict
import hashlib
from html import unescape
import json
import os
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from lxml import html
from game_packages import package_fields
from mysql_dump import read_tables
from wordpress_markup import prepare_markup, web_url

BACKEND = Path(__file__).resolve().parents[2]
POST_TYPES = {'post', 'page', 'forum_post', 'plate', 'shop_product', 'eu_release', 'eu_creator', 'arg_clue'}


def native_classpath():
    modules = ['core', 'content-contract', 'content', 'forum-contract', 'forum',
               'interaction-contract', 'interaction']
    paths = [BACKEND / ('euframe-' + module) / 'target/classes' for module in modules]
    version = ET.parse(BACKEND / 'pom.xml').findtext('.//{*}jsoup.version')
    m2 = Path(os.getenv('MAVEN_REPO_LOCAL', str(Path.home() / '.m2/repository')))
    paths.append(m2 / 'org/jsoup/jsoup' / version / ('jsoup-' + version + '.jar'))
    if any(not path.exists() for path in paths):
        raise RuntimeError('Compile euframe-content,euframe-interaction,euframe-forum with Maven -am compile first.')
    return os.pathsep.join(map(str, paths))


def attachment_index(posts, meta):
    by_url = defaultdict(set)
    images = set()
    for record in posts:
        if record['post_type'] != 'attachment' or not record['post_mime_type'].startswith('image/'):
            continue
        ident = int(record['ID'])
        images.add(ident)
        url = web_url(record['guid'])
        if url:
            by_url[url].add(ident)

    def identify(element):
        # An explicit WordPress identity is trusted only when the source URL agrees with the dump.
        ids = by_url.get(web_url(element.get('src')), set())
        explicit = element.get('data-edit-file-id') or ''
        if not explicit:
            match = re.search(r'(?:^|\s)wp-image-(\d+)(?:\s|$)', element.get('class', ''))
            explicit = match[1] if match else ''
        if explicit:
            return int(explicit) if explicit.isdecimal() and int(explicit) in ids else None
        return next(iter(ids)) if len(ids) == 1 else None

    featured = {}
    for post_id, fields in meta.items():
        slide = re.search(r'featured_slide";s:\d+:"([\d,]+)"', fields.get('zib_other_data', ''))
        values = [int(v) for v in slide[1].split(',') if v.isdecimal()] if slide else []
        thumbnail = fields.get('_thumbnail_id', '')
        refs = [{'kind': 'promotion', 'attachment_id': v, 'position': i}
                for i, v in enumerate(dict.fromkeys(values))]
        if thumbnail.isdecimal() and int(thumbnail) > 0:
            refs.append({'kind': 'cover', 'attachment_id': int(thumbnail)})
        featured[post_id] = refs
    return identify, featured, images


def taxonomy_index(dump):
    terms, taxonomies, relationships = {}, {}, defaultdict(list)
    for table, row in read_tables(dump, {'v4_terms', 'v4_term_taxonomy', 'v4_term_relationships'}):
        if table == 'v4_terms':
            terms[row['term_id']] = {'source_id': int(row['term_id']), 'name': unescape(row['name']), 'slug': row['slug']}
        elif table == 'v4_term_taxonomy':
            taxonomies[row['term_taxonomy_id']] = row['term_id'], row['taxonomy']
        else:
            relationships[int(row['object_id'])].append(row['term_taxonomy_id'])
    result = defaultdict(list)
    for post_id, ids in relationships.items():
        for tax_id in ids:
            term_id, taxonomy = taxonomies[tax_id]
            if taxonomy in {'category', 'post_tag'}:
                result[post_id].append({'kind': taxonomy, **terms[term_id]})
    return result


def extract(dump, output):
    posts, comments, meta = [], [], defaultdict(dict)
    for table, row in read_tables(dump, {'v4_posts', 'v4_comments', 'v4_postmeta'}):
        if table == 'v4_posts':
            posts.append(row)
        elif table == 'v4_comments':
            comments.append(row)
        elif row['meta_key'] in {'zib_other_data', '_thumbnail_id'}:
            meta[int(row['post_id'])][row['meta_key']] = row['meta_value'] or ''
    identify, featured, images = attachment_index(posts, meta)
    taxonomy = taxonomy_index(dump)
    attachments = {int(p['ID']): p for p in posts if p['post_type'] == 'attachment'}
    records, prepared = [], []
    counts = Counter()
    inventory = Counter()
    excluded = Counter()

    def append(record, source, excerpt=''):
        ident, kind = record['id'], record['kind']
        key = f'{kind}-{ident}'
        terms = taxonomy.get(ident, []) if kind != 'comment' else []
        media = featured.get(ident, []) if kind != 'comment' else []
        if terms:
            record['terms'] = terms
        is_game = any(term['kind'] == 'category' and term['name'] == 'MLP 游戏' for term in terms)
        promotions = [r['attachment_id'] for r in media if r['kind'] == 'promotion']
        displayed = promotions or [r['attachment_id'] for r in media if r['kind'] == 'cover']
        gallery = images.intersection(displayed) if is_game else set()
        body, refs = prepare_markup(source or '', gallery, identify, counts)
        refs.extend(media)
        for reference in refs:
            if 'attachment_id' in reference and reference['attachment_id'] not in attachments:
                reference['unresolved'] = True
                counts['missing_source_attachments'] += 1
            elif is_game and reference['kind'] == 'download' and reference.get('attachment_id') in attachments:
                attachment = attachments[reference['attachment_id']]
                if not attachment['post_mime_type'].startswith(('image/', 'audio/', 'video/')):
                    fields = package_fields(attachment)
                    reference['package'] = fields
                    if reference.get('label') == attachment['guid'].rsplit('/', 1)[-1]:
                        reference['label'] = fields['file_name']
                    counts['game_package_metadata'] += 1
        record['media_references'] = refs
        record['source_body_sha256'] = hashlib.sha256((source or '').encode()).hexdigest()
        prepared.append((key, kind, body))
        if excerpt:
            summary, _ = prepare_markup(excerpt, set(), identify, counts)
            prepared.append((key + '-summary', kind, summary))
        records.append(record)
        inventory[kind] += 1

    for p in posts:
        kind = p['post_type']
        if kind not in POST_TYPES or p['post_status'] in {'trash', 'auto-draft'}:
            excluded[kind + '/' + p['post_status']] += 1
            continue
        append({'id': int(p['ID']), 'kind': kind, 'status': p['post_status'],
                'source_author_id': int(p['post_author']), 'source_parent_id': int(p['post_parent']),
                'password_protected': bool(p['post_password']), 'title': unescape(p['post_title']),
                'source_date': p['post_date']}, p['post_content'], p['post_excerpt'])
    post_types = {int(p['ID']): p['post_type'] for p in posts}
    for c in comments:
        if c['comment_type'] not in {'', 'comment'} or c['comment_approved'] in {'trash', 'post-trashed', 'spam'}:
            excluded['comment/' + (c['comment_approved'] if c['comment_type'] == 'comment' else c['comment_type'])] += 1
            continue
        append({'id': int(c['comment_ID']), 'kind': 'comment', 'status': c['comment_approved'],
                'source_post_id': int(c['comment_post_ID']), 'source_post_type': post_types.get(int(c['comment_post_ID'])),
                'source_parent_id': int(c['comment_parent']), 'source_author_id': int(c['user_id']),
                'author_name': c['comment_author'], 'source_date': c['comment_date']}, c['comment_content'])

    payload = ''.join(key + '\t' + kind + '\t' + base64.b64encode(body.encode()).decode() + '\n'
                      for key, kind, body in prepared)
    args = ['java', '-Dfile.encoding=UTF-8', '-cp', native_classpath(),
            str(Path(__file__).with_name('CanonicalizeBodies.java'))]
    result = subprocess.run(args, input=payload, stdout=subprocess.PIPE, text=True, encoding='utf-8', check=True)
    clean = {}
    for line in result.stdout.splitlines():
        key, value = line.split('\t')
        clean[key] = base64.b64decode(value, validate=True).decode()
    if set(clean) != {key for key, _, _ in prepared}:
        raise ValueError('Incomplete sanitizer output')

    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise FileExistsError(output)
    with TemporaryDirectory(dir=output.parent) as temporary:
        stage = Path(temporary) / 'export'
        stage.mkdir()
        with (stage / 'content.jsonl').open('w', encoding='utf-8', newline='\n') as stream:
            for record in records:
                key = f"{record['kind']}-{record['id']}"
                record['body_html'] = clean[key]
                summary = clean.get(key + '-summary', '')
                if summary:
                    record['summary'] = html.fragment_fromstring(summary, create_parent='div').text_content()
                stream.write(json.dumps(record, ensure_ascii=False) + '\n')
        used = {r['attachment_id'] for row in records for r in row['media_references'] if 'attachment_id' in r}
        with (stage / 'attachments.jsonl').open('w', encoding='utf-8', newline='\n') as stream:
            for ident in sorted(used.intersection(attachments)):
                a = attachments[ident]
                stream.write(json.dumps({'source_id': ident, 'url': web_url(a['guid']), 'mime_type': a['post_mime_type'],
                                         'title': unescape(a['post_title'])}, ensure_ascii=False) + '\n')
        report = {'dump_sha256': hashlib.sha256(dump.read_bytes()).hexdigest(), 'records': dict(inventory),
                  'total': len(records), 'native_idempotence_checks': len(prepared), 'transformations': dict(counts),
                  'referenced_attachments': len(used.intersection(attachments)),
                  'media_references': dict(Counter(r['kind'] for row in records for r in row['media_references'])),
                  'excluded_posts_and_comments': dict(sorted(excluded.items())),
                  'files': {f.name: hashlib.sha256(f.read_bytes()).hexdigest() for f in stage.iterdir()}}
        (stage / 'summary.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
        stage.rename(output)
    print(json.dumps(report, ensure_ascii=False))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('dump', type=Path)
    parser.add_argument('output', type=Path)
    options = parser.parse_args()
    extract(options.dump, options.output)
