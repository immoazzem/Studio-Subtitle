import copy
import subprocess
import unittest
from pathlib import Path
from word_mapper_parity import verify_word_mapper

class WordMapperParityTests(unittest.TestCase):
    def setUp(self):
        self.exe = Path(__file__).with_name("word_mapper_cli")
        self.text=[1,2,3]
        self.pairs=[(0,0),(0,10),(1,10),(2,20),(3,30)]
        self.probs=[.2,.6,.8]
        self.words=[dict(tokens=[1,2],start=0.,end=.4,probability=.4),dict(tokens=[3],start=.4,end=.6,probability=.8)]

    def check(self):
        return verify_word_mapper(self.exe,self.pairs,self.probs,self.words,self.text)

    def test_valid(self):
        self.assertEqual(self.check(),2)

    def test_timing_mismatch(self):
        self.words[0]['end']=.42
        with self.assertRaisesRegex(ValueError,'timing/confidence differs'): self.check()

    def test_confidence_mismatch(self):
        self.probs[0]=.4
        with self.assertRaisesRegex(ValueError,'timing/confidence differs'): self.check()

    def test_skipped_row(self):
        self.pairs=[(0,0),(2,20),(3,30)]
        with self.assertRaises(subprocess.CalledProcessError): self.check()

    def test_reordered_tokens(self):
        self.words[0]['tokens']=[2,1]
        with self.assertRaisesRegex(ValueError,'omitted/reordered'): self.check()

    def test_trailing_input(self):
        r=subprocess.run([str(self.exe)],input='1 2 1\n0 0\n1 1\n.5\n1\nextra\n',text=True,capture_output=True)
        self.assertNotEqual(r.returncode,0)
        self.assertIn('trailing',r.stderr)

if __name__ == '__main__': unittest.main()
