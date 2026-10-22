"""Classify saved T3 delegation/status responses without treating a task ID as success."""
import argparse
import json
from pathlib import Path


def classify(result):
    if not isinstance(result, dict):
        return 'unknown'
    if result.get('isError') or result.get('error'):
        return 'failed'
    if isinstance(result.get('structuredContent'), dict):
        return classify(result['structuredContent'])
    content = result.get('content')
    if isinstance(content, list):
        texts = [block.get('text', '') for block in content if block.get('type') == 'text']
        decoded = []
        for text in texts:
            try:
                decoded.append(classify(json.loads(text)))
            except (ValueError, TypeError):
                if text.strip():
                    return 'unknown'  # Unstructured text is never evidence of running.
        if len(decoded) == 1:
            return decoded[0]
        return 'unknown'
    status = result.get('status')
    if status in {'failed', 'cancelled'} or result.get('latestTerminalStatus') in {'failed', 'cancelled'}:
        return 'failed'
    if status in {'queued', 'preparing', 'starting', 'waiting', 'running', 'completed'} and result.get('taskId'):
        return status
    return 'unknown'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('response', type=Path)
    args = parser.parse_args()
    try:
        state = classify(json.loads(args.response.read_text(encoding='utf-8-sig')))
    except (ValueError, OSError):
        state = 'unknown'
    print(state)
    return int(state in {'unknown', 'failed'})

if __name__ == '__main__':
    raise SystemExit(main())
