"""Safe bounded parsing follows the official archive's metadata prefix, never deserializes pickle."""
import io
import pickle
import unittest
import zipfile

from target_bundle import DIMS

def header(values,other=False):
    data={"other":42} if other else {"dims":values,"model_state_dict":None}
    out=io.BytesIO()
    with zipfile.ZipFile(out,"w",compression=zipfile.ZIP_STORED) as z:z.writestr("archive/data.pkl",pickle.dumps(data,protocol=2))
    return out.getvalue()

class Check(unittest.TestCase):
    def test_only_checkpoint_dimensions_no_tensor_deserialization(self):
        from official_source import archive_dimensions
        self.assertEqual(archive_dimensions(header(DIMS)),DIMS)
    def test_wrong_architecture_wrong_member_and_missing_data_rejected(self):
        from official_source import archive_dimensions
        for b in [header({**DIMS,"n_audio_head":6}),header({},True),b"not a checkpoint",header(DIMS)[:65]]:
            with self.assertRaises(ValueError): archive_dimensions(b)
if __name__=="__main__":unittest.main()
