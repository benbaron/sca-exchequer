import os
import unittest
from contextlib import redirect_stdout
from io import StringIO
from backtrace import Trace, parents, covers

class BackwardTraceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.trace=Trace(os.getenv('WORKBOOK'))

    def verify(self,*groups):
        path=[s+'!'+c for s,cols in groups for c in cols.split()]
        with redirect_stdout(StringIO()):
            self.trace.path(path)

    def test_expense(self):
        self.verify(('BalanceStmt','J37 J36'),('IncomeStmt','H45 H44 H42 O49 M49'),
                    ('Ledger','TT28 TH28 AR103 AH103'))

    def test_cash(self):
        self.verify(('BalanceStmt','J37 J35 J33 J24 J15 I15 I12 I8'),
                    ('Summary','H13'),('Outstanding','AJ53 AI53 O43 K43 P43 Q42'))

    def test_bank(self):
        self.verify(("Accounts","X12 N12 N11 N9"))
        self.verify(("Accounts","N12 N8 AM10"),("Ledger","UK9 U103 E103"))
        self.verify(("Accounts","N12 N11 N10 AM12"),("Ledger","UK36 AB103 U103 E103"))
        self.verify(("Accounts","N12 N11 N10 AM14"),("Outstanding","BA38 V14 U14 L14"))

    def test_parser(self):
        self.assertEqual(list(parents('Ledger','IF(A3="X99",\'Assets&Inventory\'!$AX$10,0)')),
                         ['Ledger!A3','Assets&Inventory!AX10'])
        self.assertFalse(covers('Ledger!TF9:TU48','Ledger!TV28'))
        self.assertFalse(covers('Ledger!TF9:TU48','Summary!TT28'))
        self.assertIn('broken reference',self.trace.edges('Ledger!FP66')[1])

    @unittest.skipUnless(os.getenv('WORKBOOK'),'private workbook optional')
    def test_dynamic(self):
        self.assertIn("Difference",self.trace.context("Accounts!N12"))
        self.assertIn("visible light-blue",self.trace.label("Accounts!N9"))
        self.assertIn("Date Shows",self.trace.context("Ledger!E103"))
        self.assertIn("Undeposited Checks",self.trace.context("Outstanding!AJ54"))
        self.assertIn("Cash",self.trace.context("Summary!H14"))
        self.assertIn("Checks",self.trace.context("BalanceStmt!I9"))
        links=' '.join('HS'+str(r) for r in range(76,103))
        self.verify(('Outstanding','Q42'),('Ledger',links+' HR103 U103 E103'))
        self.verify(('Outstanding','K42 AC42'),('Ledger','C76 AO76 AH76'))
        self.assertIn('unresolved INDIRECT',self.trace.edges('Outstanding!AC43')[1])
        for key in ['Ledger!AH103','Ledger!E103','Outstanding!K14']:
            self.assertIn('visible light-blue',self.trace.label(key))

if __name__=='__main__':
    unittest.main()
