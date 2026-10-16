import unittest
from unittest.mock import patch
from setup_agent import identity, setup

USER = {'id': 123, 'login': 'example'}
class IdentityTest(unittest.TestCase):
    def test_validate_identity(self):
        self.assertEqual('123+example@users.noreply.github.com', identity(USER))
        for bad in ({'id': 0, 'login': 'example'}, {'id': True, 'login':'a'}, {'id': 1, 'login':'a\nx'}):
            with self.assertRaises(ValueError):
                identity(bad)

    @patch('setup_agent.git')
    def test_check_never_writes_config(self, git):
        git.return_value = 'Example <123+example@users.noreply.github.com> 123456 +0000'
        setup(True, USER)
        self.assertFalse(any(c.args[:1] == ('config',) for c in git.call_args_list))

    @patch('setup_agent.git')
    def test_local_config_only_and_environment_override_rejected(self, git):
        git.side_effect = lambda *args, **kwargs: 'Example' if args == ('config', 'user.name') else 'Example <private@example.com> 123456 +0000'
        with self.assertRaises(ValueError):
            setup(False, USER)
        git.assert_any_call('config', '--local', 'user.email', identity(USER))
        self.assertFalse(any('--global' in c.args for c in git.call_args_list))

if __name__ == '__main__':
    unittest.main()
