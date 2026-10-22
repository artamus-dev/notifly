"""Configure this repository's verified GitHub noreply identity before committing."""
import argparse
import json
import re
import subprocess


def git(*args, allow_missing=False):
    try:
        return subprocess.check_output(['git', *args], text=True, encoding='utf-8').strip()
    except subprocess.CalledProcessError as error:
        if allow_missing and error.returncode == 1:
            return ''
        raise


def identity(user):
    login, number = user.get('login', ''), user.get('id')
    if not re.fullmatch(r'[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})', login) or not isinstance(number, int) or isinstance(number, bool) or number <= 0:
        raise ValueError('Invalid GitHub identity')
    return f'{number}+{login}@users.noreply.github.com'


def setup(check=False, user=None):
    git('rev-parse', '--show-toplevel')
    if user is None:
        user = json.loads(subprocess.check_output(['gh', 'api', 'user'], text=True, encoding='utf-8'))
    email = identity(user)
    if not check:
        # Repository-local only; user/global configuration is untouched.
        git('config', '--local', 'user.email', email)
        if not git('config', 'user.name', allow_missing=True):
            git('config', '--local', 'user.name', user.get('name') or user['login'])
        git('config', '--local', 'core.hooksPath', '.githooks')
    for role in ('AUTHOR', 'COMMITTER'):
        actual = git('var', 'GIT_' + role + '_IDENT')
        if not re.search(r'<' + re.escape(email) + r'> \d+ [+-]\d{4}$', actual):
            raise ValueError(f'{role.title()} identity differs from verified noreply; inspect local config and GIT_* overrides')
    return 'Verified GitHub noreply identity for author and committer (repository-local).'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--github-id', type=int, help='Previously verified GitHub numeric ID, for offline use')
    parser.add_argument('--github-login', help='Previously verified GitHub login, for offline use')
    args = parser.parse_args()
    if bool(args.github_id) != bool(args.github_login):
        parser.error('Supply both --github-id and --github-login')
    user = {'id': args.github_id, 'login': args.github_login} if args.github_login else None
    try:
        print(setup(args.check, user))
        return 0
    except (ValueError, OSError, subprocess.SubprocessError):
        print('Identity setup/check failed. Check gh authentication, Git configuration, and identity overrides.')
        return 1

if __name__ == '__main__':
    raise SystemExit(main())
