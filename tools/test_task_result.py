import unittest
from task_result import classify

class TaskResultTest(unittest.TestCase):
    def test_task_id_is_not_acceptance(self):
        self.assertEqual('unknown', classify({'taskId':'one'}))
        self.assertEqual('queued', classify({'taskId':'one', 'status':'queued'}))
        self.assertEqual('running', classify({'taskId':'one', 'status':'running'}))

    def test_errors_override_status(self):
        for result in ({'isError':True, 'structuredContent':{'taskId':'x','status':'running'}},
                       {'taskId':'x','status':'running','latestTerminalStatus':'failed'},
                       {'taskId':'x','status':'failed'}):
            self.assertEqual('failed', classify(result))

    def test_plain_error_never_running(self):
        self.assertEqual('unknown', classify({'content':[{'type':'text','text':'Claude API rate limit reached. Try again later.'}]}))
        self.assertEqual('running', classify({'content':[{'type':'text','text':'{"taskId":"x","status":"running"}'}]}))

if __name__ == '__main__':
    unittest.main()
