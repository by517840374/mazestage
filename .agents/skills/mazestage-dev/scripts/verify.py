"""Run the MazeStage regression suite and match named acceptance cases to JUnit XML."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[4]
BUILD = ROOT / 'app/build'
APK = BUILD / 'outputs/apk/debug/app-debug.apk'
PACKAGE = 'com.example.mazestage.'


def read_json(path):
    value = json.loads(path.read_text(encoding='utf-8-sig'))
    if not isinstance(value, dict):
        raise ValueError(f'{path} must contain an object')
    return value


def filled(value):
    return isinstance(value, str) and bool(value.strip())


def read_spec(path):
    spec = read_json(path)
    automated = spec.get('automated')
    device = spec.get('device')
    if not filled(spec.get('goal')) or not isinstance(automated, dict) or not isinstance(device, dict):
        raise ValueError('Expected goal, automated and device fields')
    if not automated and not device:
        raise ValueError('Define at least one acceptance case')
    for title, tests in automated.items():
        if not filled(title) or not isinstance(tests, list) or not tests or not all(map(filled, tests)):
            raise ValueError(f'Expected named JUnit methods for {title}')
    for key, scenario in device.items():
        if not filled(key) or not filled(scenario):
            raise ValueError('Missing device case ID or scenario')
    return spec


def check_tests(automated):
    passed = set()
    for path in (BUILD / 'test-results/testDebugUnitTest').glob('TEST-*.xml'):
        for case in ET.parse(path).iter('testcase'):
            name = case.attrib['classname'].removeprefix(PACKAGE) + '.' + case.attrib['name']
            if any(child.tag in ('failure', 'error', 'skipped') for child in case):
                raise ValueError(f'Failed or skipped test: {name}')
            passed.add(name)
    if not passed:
        raise ValueError('No JUnit results found')
    print(f'JUnit: {len(passed)} passed')
    for title, tests in automated.items():
        missing = sorted(set(tests) - passed)
        if missing:
            raise ValueError(f'{title} — missing test: {missing}')
        print(f'PASS  {title}')


def check_device(spec, digest, evidence):
    cases = spec['device']
    if not cases:
        if evidence:
            raise ValueError('This spec has no device cases')
        return 0
    spec_hash = hashlib.sha256(json.dumps(spec, sort_keys=True).encode()).hexdigest()
    if evidence is None:
        template = BUILD / 'reports/mazestage' / f'{digest[:12]}-{spec_hash[:12]}.json'
        template.parent.mkdir(exist_ok=True, parents=True)
        record = dict(apk_sha256=digest, spec_sha256=spec_hash, device='', os='', date='',
                      results={key: dict(scenario=text, status='pending', observation='')
                               for key, text in cases.items()})
        if not template.exists():
            with template.open('x', encoding='utf-8') as stream:
                json.dump(record, stream, indent=2, ensure_ascii=False)
        print(f'PENDING  {len(cases)} device checks. Copy and fill {template.relative_to(ROOT)}')
        return 2
    record = read_json(evidence)
    if record.get('apk_sha256') != digest or record.get('spec_sha256') != spec_hash:
        raise ValueError('Device record belongs to a different APK or specification')
    results = record.get('results')
    if not isinstance(results, dict) or results.keys() != cases.keys():
        raise ValueError('Device case IDs do not match the specification')
    pending = False
    for key, scenario in cases.items():
        result = results[key]
        if not isinstance(result, dict) or result.get('scenario') != scenario:
            raise ValueError(f'Invalid device scenario: {key}')
        status = result.get('status')
        if status == 'pending':
            print(f'PENDING  {key}')
            pending = True
        elif status != 'pass' or not filled(result.get('observation')):
            raise ValueError(f'Device case {key}: {status} or missing observation')
        else:
            print(f'RECORDED  {key}: {result["observation"]}')
    if pending:
        return 2
    if not all(filled(record.get(k)) for k in ('device', 'os', 'date')):
        raise ValueError('Provide device, os and date in the device record')
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('spec', nargs='?', type=Path, help='Feature specification JSON')
    parser.add_argument('--evidence', type=Path, help='Completed headset test record')
    args = parser.parse_args()
    if args.evidence and not args.spec:
        parser.error('--evidence requires a specification')
    spec = read_spec(args.spec) if args.spec else {'automated': {}, 'device': {}}
    if args.spec:
        print(spec['goal'], flush=True)
    wrapper = ROOT / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
    subprocess.run([str(wrapper), ':app:testDebugUnitTest', ':app:assembleDebug', '--console=plain', '-q'],
                   cwd=ROOT, check=True)
    check_tests(spec['automated'])
    with APK.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    print(f'APK  {APK.relative_to(ROOT)}  SHA256={digest}')
    return check_device(spec, digest, args.evidence)


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (OSError, ValueError, KeyError, ET.ParseError, subprocess.CalledProcessError) as error:
        print(f'FAIL  {error}', file=sys.stderr)
        sys.exit(1)
