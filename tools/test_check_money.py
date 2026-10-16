import unittest
from check_money import check_source

class MoneyCheckTest(unittest.TestCase):
    def test_reject_lossy_money(self):
        for code in ('minor.toFloat()', 'state.balanceMinor.toDouble()',
                     'val x = minor\nAnimatable(x.toFloat())',
                     'animateLongAsState(amount)', 'val balance: Double = 1.0',
                     '"${minor.toDouble()}"', 'rememberCountUp(minor)', 'minor / 100f', 'amountMinor * 0.5', 'val amount = 1.5', '0.5f * amountMinor', '0.5f * row.amountMinor', '1e-3 * row.amountMinor', 'amountMinor * 1_000.5', 'amountMinor * -1e-3', 'val amount = -1.2'):
            with self.subTest(code=code):
                self.assertTrue(check_source(code))

    def test_allow_geometry_classifiers_and_ratios(self):
        for code in ('val x: Float = width.toFloat()', 'scores.map { it.toDouble() }',
                     'val ratio = amount.toFloat() / totalMinor.toFloat()',
                     'val ratio = (amount / totalMinor).toFloat()',
                     'animateFloatAsState(scale)',
                     '// minor.toFloat()\nval s = "minor.toDouble()"',
                     '/* nested /* minor.toFloat() */ comment */',
                     'fun a() { val x = minor }\nfun b() { x.toFloat() }'):
            with self.subTest(code=code):
                self.assertEqual([], check_source(code))

    def test_template_with_braces_inside_literal(self):
        self.assertTrue(check_source('"${f("}", minor.toFloat())}"'))

    def test_division_by_currency_scale_is_not_ratio(self):
        self.assertTrue(check_source('(amount / 100).toDouble()'))

if __name__ == '__main__':
    unittest.main()
