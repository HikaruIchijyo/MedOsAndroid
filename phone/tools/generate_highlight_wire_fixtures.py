"""Generate synthetic native decoder vectors from the actual reviewed B1/B2 code."""
import json
from pathlib import Path
import sqlite3
import sys
import uuid

source = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(source / 'app/backend'))
import study_highlights as highlights
import sync_records as sync

db = sqlite3.connect(':memory:')
highlights.ensure_schema(db)
owner, origin, entity, other = 'a' * 64, 'b' * 32, 'c' * 32, 'd' * 32
value = dict(source='uworld', document_id='42', section='article', exact='A😀B', prefix='', suffix='',
             start=1, end=5, color='purple', style='strikethrough', note='synthetic <note>\n"\\')

def change(item=entity, revision=0, value=value, deleted=False, operation=None):
    operation = operation or str(uuid.uuid4())
    request = dict(entity_id=item, generation=1, base_revision=revision, value=value, deleted=deleted, operation=operation)
    db.execute('BEGIN IMMEDIATE')
    result = highlights.mutate(db, account_id=owner, origin='desktop', **request)
    db.commit()
    return dict(request, domain=highlights.DOMAIN), result

push, receipt = change()
snapshot_start = {'cursor': sync.begin_snapshot(db, owner=owner, origin=origin)}
snapshot = sync.snapshot_page(db, owner=owner, origin=origin, cursor=snapshot_start['cursor'])
change(revision=1, value=dict(value, note='edited on desktop'))
change(item=other)
change(item=other, revision=1, value=None, deleted=True)
conflict_push, conflict_receipt = change(revision=1, value=dict(value, note='stale phone intent'))
_, duplicate_receipt = change(operation=push['operation'])
tail = sync.pull_page(db, owner=owner, origin=origin, cursor=snapshot['cursor'])
conflicts = sync.conflict_page(db, owner=owner, origin=origin)
db.execute('BEGIN IMMEDIATE')
sync.reset_domain(db, owner=owner, domain=highlights.DOMAIN, origin='desktop', operation=str(uuid.uuid4()),
                  generation=1, apply=lambda c, _: c.execute('DELETE FROM study_owned_highlights WHERE account_id=?', (owner,)))
db.commit()
reset_tail = sync.pull_page(db, owner=owner, origin=origin, cursor=tail['cursor'])
db.execute('BEGIN IMMEDIATE')
sync.acknowledge(db, owner=owner, origin=origin, cursor=reset_tail['cursor'])
ack = {'acknowledged_sequence': sync.acknowledged(db, owner, origin)}
db.commit()
root = source / 'phone/app/src/test/resources/highlight-wire'
root.mkdir(parents=True, exist_ok=True)
for name, data in dict(push=push, receipt=receipt, duplicate_receipt=duplicate_receipt,
                       snapshot_start=snapshot_start, snapshot=snapshot, tail=tail, conflicts=conflicts,
                       conflict_push=conflict_push, conflict_receipt=conflict_receipt, reset_tail=reset_tail, ack=ack).items():
    (root / (name + '.json')).write_text(json.dumps(data, ensure_ascii=False, sort_keys=True, separators=(',', ':')) + '\n', encoding='utf-8')
print('Generated 11 synthetic wire vectors from actual B1/B2 storage; no disk database or account opened.')
