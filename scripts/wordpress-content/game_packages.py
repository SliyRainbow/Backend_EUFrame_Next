"""Normalize filenames and explicit distribution markers on imported game downloads."""
import re
from urllib.parse import unquote, urlsplit


def package_fields(attachment):
    source_name = unquote(urlsplit(attachment['guid']).path.rsplit('/', 1)[-1])
    name = re.sub(r'^(?:\d{14,17}-)+', '', source_name) or source_name
    lower = name.casefold()
    patterns = {
        'ANDROID': r'android|\.apk$', 'IOS': r'iphone|ipad|\.ipa$|(?<![a-z])ios(?![a-z])',
        'LINUX': r'linux|appimage|\.deb$', 'MACOS': r'macos|osx|\.dmg$|(?<![a-z])mac(?![a-z])',
        'WINDOWS': r'windows|\.exe$|(?<![a-z])(?:win(?:32|64)?|pc)(?![a-z])'
    }
    platforms = [key for key, pattern in patterns.items() if re.search(pattern, lower)]
    if re.search(r'arm64|aarch64', lower):
        arch = 'ARM64'
    elif re.search(r'(?<![a-z])arm(?![a-z0-9])', lower):
        arch = 'ARM'
    elif re.search(r'x86[_-]?64|amd64|win(?:dows)?64|64[- ]?bit|64位|(?<![a-z])x64(?![a-z0-9])', lower):
        arch = 'X64'
    elif re.search(r'win(?:dows)?32|i[3-6]86|32[- ]?bit|32位|(?<![a-z])x86(?![a-z0-9])', lower):
        arch = 'X86'
    else:
        arch = 'ANY'
    return {'file_name': name, 'platform': platforms[0] if len(platforms) == 1 else 'OTHER', 'architecture': arch}
