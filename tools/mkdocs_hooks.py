"""MkDocs hook: turn links to unpublished (private) files into plain text.

The docs site publishes an allow-list (tools/stage_docs.py) from a private repo,
so links to anything else would 404 and GitHub URLs are not public either.
"""

import posixpath
import re

LINK = re.compile(r"(?<!!)\[([^\]]*)\]\(([^)\s]+)\)")
SCHEME_OR_ANCHOR = re.compile(r"[a-z][a-z0-9+.-]*:|#", re.IGNORECASE)


def on_page_markdown(markdown, page, files, **kwargs):
    base = posixpath.dirname(page.file.src_uri)

    def unlink(match):
        text, target = match.groups()
        if SCHEME_OR_ANCHOR.match(target):
            return match.group(0)
        path = posixpath.normpath(posixpath.join(base, target.split("#")[0]))
        return match.group(0) if files.get_file_from_path(path) else text

    return LINK.sub(unlink, markdown)
