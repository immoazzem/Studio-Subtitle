"""Local regression tests; no network, device, build, or model bytes."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

import prepare
import preflight

ROOT = Path(__file__).resolve().parents[2]
BASE = '2c09db3c1e79124cb847d8c8d95d739c0813017c'
JOBS = Path('app/src/main/java/com/studiosubtitle/StudioJobs.kt')


class PreparationTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.temp = Path(self.tmp.name)
        self.event = self.temp / 'event.json'
        self.event.write_text(json.dumps({'repository': {'full_name': 'immoazzem/Studio-Subtitle', 'private': False, 'visibility': 'public'}, 'ref': 'refs/heads/qa/pipeline-publish-phase-witness'}))
        self.env = {'GITHUB_ACTIONS': 'true', 'GITHUB_EVENT_NAME': 'push', 'GITHUB_REPOSITORY': 'immoazzem/Studio-Subtitle', 'GITHUB_REF': 'refs/heads/qa/pipeline-publish-phase-witness', 'GITHUB_EVENT_PATH': str(self.event), 'GITHUB_SERVER_URL': 'https://github.com'}
        self.src = subprocess.check_output(['git','show',f'{BASE}:{JOBS}'], cwd=ROOT).decode()

    def test_guard_only_exact_public_repo_branch(self):
        prepare.guard(self.env)
        for k, val in [('GITHUB_ACTIONS','false'), ('GITHUB_EVENT_NAME','pull_request'), ('GITHUB_REPOSITORY','other/Studio-Subtitle'), ('GITHUB_REF','refs/heads/main'), ('GITHUB_REF','refs/heads/qa/pipeline-owned-fixture'), ('GITHUB_REF','refs/tags/qa/pipeline-publish-phase-witness'), ('GITHUB_REF','refs/heads/qa/pipeline-publish-phase-witness-near'), ('GITHUB_SERVER_URL','https://example.com')]:
            with self.subTest(k=k,val=val), self.assertRaises(ValueError):
                prepare.guard(self.env | {k:val})
        for repo in [{'full_name':'immoazzem/Studio-Subtitle', 'private':True, 'visibility':'private'}, {'full_name':'immoazzem/Studio-Subtitle'}, {'full_name':'other/Studio-Subtitle','private':False,'visibility':'public'}]:
            self.event.write_text(json.dumps({'repository':repo,'ref':self.env['GITHUB_REF']}))
            with self.assertRaises(ValueError): prepare.guard(self.env)

    def tree(self):
        return {p.relative_to(self.temp).as_posix(): p.read_bytes() for p in self.temp.rglob('*') if p.is_file()}

    def test_exact_two_pins_only_and_second_run_refused(self):
        (self.temp / JOBS).parent.mkdir(parents=True)
        (self.temp / JOBS).write_text(self.src)
        release = self.temp/'app/src/release/java/Sample.kt'
        release.parent.mkdir(parents=True)
        release.write_bytes(b'unchanged release')
        before = self.tree()
        prepare.rewrite(self.temp, self.src)
        after = self.tree()
        changed={p for p in before.keys()|after.keys() if before.get(p)!=after.get(p)}
        self.assertEqual(changed,{str(JOBS),'app/src/debug/AndroidManifest.xml','app/src/debug/res/xml/qa_pipeline_owned_network.xml'})
        rewritten = (self.temp / JOBS).read_text()
        self.assertEqual(rewritten.count('http://127.0.0.1:37371/'),2)
        self.assertEqual(rewritten.count('https://huggingface.co/'),self.src.count('https://huggingface.co/')-2)
        self.assertEqual(prepare.restore_catalog(rewritten),self.src)
        with self.assertRaises(ValueError): prepare.rewrite(self.temp, self.src)
        self.assertEqual(after,self.tree())

    def test_publication_source_inventory_fails_closed(self):
        current=['M\t'+p for p in sorted(preflight.REQUIRED-{preflight.PUBLICATION_CLASS})]+['A\t'+preflight.PUBLICATION_CLASS]
        preflight.validate_app_diff(current)
        for forbidden in ('app/build.gradle.kts',str(JOBS),'app/src/release/'+str(prepare.FACTORY),
                          'app/src/main/java/com/studiosubtitle/MainActivity.kt'):
            with self.assertRaises(ValueError): preflight.validate_app_diff(current+['M\t'+forbidden])
        with self.assertRaises(ValueError): preflight.validate_app_diff(current[:-1])
        with self.assertRaises(ValueError): preflight.validate_app_diff(current[:-1]+['M\t'+preflight.PUBLICATION_CLASS])

    def test_release_source_must_be_exact_null_and_passthrough(self):
        release=(ROOT/'app/src/release'/prepare.FACTORY).read_bytes()
        preflight.release_factory_guard(release)
        for changed in [release.replace(b'= null',b'= injected()'), release.replace(b'= action()',b'= otherAction()'), release+b'\nval hidden = true\n']:
            with self.assertRaises(ValueError):
                preflight.release_factory_guard(changed)

    def test_all_known_extra_model_urls_disabled_in_disposable(self):
        for path in prepare.MODEL_SOURCE_COUNTS:
            (self.temp/path).parent.mkdir(parents=True, exist_ok=True)
            (self.temp/path).write_bytes(prepare.git(ROOT,'show',f'{BASE}:{path}'))
        prepare.rewrite(self.temp,self.src)
        needles = prepare.disable_extra_origins(ROOT,self.temp)
        self.assertEqual(len(needles),12)
        for path in prepare.MODEL_SOURCE_COUNTS:
            data=(self.temp/path).read_text()
            self.assertNotIn('https://huggingface.co/', data)
            self.assertNotIn('https://raw.githubusercontent.com/', data)
        before=self.tree()
        with self.assertRaises(ValueError): prepare.disable_extra_origins(ROOT,self.temp)
        self.assertEqual(before,self.tree())

    def test_prior_worker_substitution_is_exact_and_disposable_only(self):
        (self.temp / JOBS).parent.mkdir(parents=True)
        (self.temp / JOBS).write_text(self.src)
        for path in prepare.PRIOR_FILES:
            (self.temp/path).parent.mkdir(parents=True,exist_ok=True)
            (self.temp/path).write_bytes(b'candidate stand-in')
        (self.temp/prepare.PRIOR_REMOVE).write_bytes(b'candidate-only body')
        before=self.tree()
        with self.assertRaises((ValueError, FileNotFoundError)):
            prepare.restore_prior(ROOT,self.temp)
        self.assertEqual(before,self.tree())
        prepare.rewrite(self.temp,self.src)
        for path in prepare.MODEL_SOURCE_COUNTS:
            if path != JOBS:
                (self.temp/path).parent.mkdir(parents=True,exist_ok=True)
                (self.temp/path).write_bytes(prepare.git(ROOT,'show',f'{BASE}:{path}'))
        prepare.disable_extra_origins(ROOT,self.temp)
        before=self.tree()
        with self.assertRaises(ValueError): prepare.restore_prior(ROOT,self.temp,'HEAD~1')
        self.assertEqual(before,self.tree())
        prepare.restore_prior(ROOT,self.temp)
        after=self.tree()
        self.assertEqual({p for p in before.keys()|after.keys() if before.get(p)!=after.get(p)},
                         {str(p) for p in (*prepare.PRIOR_FILES,prepare.PRIOR_REMOVE)})
        for path in prepare.PRIOR_FILES:
            self.assertEqual((self.temp/path).read_bytes(),prepare.git(ROOT,'show',f'{prepare.PRIOR}:{path}'))

    def test_exact_failing_publisher_no_trace_restore(self):
        # Both builds share identical disposable catalog/policy and instrumentation.
        for path in (*prepare.MODEL_SOURCE_COUNTS,*prepare.NO_TRACE_FILES):
            (self.temp/path).parent.mkdir(parents=True,exist_ok=True)
            (self.temp/path).write_bytes(prepare.git(ROOT,'show',f'HEAD:{path}'))
        prepare.rewrite(self.temp,self.src); prepare.disable_extra_origins(ROOT,self.temp)
        before=self.tree()
        with self.assertRaises(ValueError): prepare.restore_no_trace(ROOT,self.temp,prepare.PRIOR)
        self.assertEqual(self.tree(),before)
        held=self.temp/prepare.NO_TRACE_FILES[0];held.write_bytes(b'foreign')
        with self.assertRaises(ValueError): prepare.restore_no_trace(ROOT,self.temp)
        self.assertEqual(held.read_bytes(),b'foreign')
        held.write_bytes(before[str(prepare.NO_TRACE_FILES[0])])
        prepare.restore_no_trace(ROOT,self.temp)
        after=self.tree()
        self.assertEqual({p for p in set(before)|set(after) if before.get(p)!=after.get(p)},
                         set(map(str,prepare.NO_TRACE_FILES)))
        for path in prepare.NO_TRACE_FILES:
            self.assertEqual((self.temp/path).read_bytes(),prepare.git(ROOT,'show',f'{prepare.NO_TRACE_REV}:{path}'))

    def test_preexisting_policy_rejected_without_mutation(self):
        (self.temp/JOBS).parent.mkdir(parents=True)
        (self.temp/JOBS).write_text(self.src)
        (self.temp/prepare.CONFIG).parent.mkdir(parents=True)
        (self.temp/prepare.CONFIG).write_text("existing")
        before=self.tree()
        with self.assertRaises(ValueError): prepare.rewrite(self.temp,self.src)
        self.assertEqual(before,self.tree())

    def test_changed_catalog_or_duplicate_pin_refused_before_writes(self):
        (self.temp / JOBS).parent.mkdir(parents=True)
        for s in [self.src.replace('874188075','874188076'), self.src + '\n' + prepare.pinned_record(self.src,'speech')]:
            (self.temp / JOBS).write_text(s)
            before=self.tree()
            with self.assertRaises(ValueError): prepare.rewrite(self.temp,self.src)
            self.assertEqual(before,self.tree())


if __name__ == '__main__':
    unittest.main()
