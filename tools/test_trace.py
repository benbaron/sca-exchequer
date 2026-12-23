import os
import unittest
from contextlib import redirect_stdout
from io import StringIO
from backtrace import FormulaTrace, find_parents, covers_target

class BackwardTraceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        """Load the trace catalog once and attach optional private workbook evidence."""
        cls.trace=FormulaTrace(os.getenv('WORKBOOK'))

    def verify_trace(self,*groups):
        """Expand grouped worksheet coordinates and validate the path without printing its trace."""
        path=[sheet+'!'+address for sheet,addresses in groups for address in addresses.split()]
        with redirect_stdout(StringIO()):
            self.trace.verify_path(path)

    def test_trace_expense(self):
        """Trace the income side of reconciliation back to a ledger expense split."""
        self.verify_trace(('BalanceStmt','J37 J36'),('IncomeStmt','H45 H44 H42 O49 M49'),
                    ('Ledger','TT28 TH28 AR103 AH103'))

    def test_trace_cash(self):
        """Trace the net worth side through cash to the outstanding register."""
        self.verify_trace(('BalanceStmt','J37 J35 J33 J24 J15 I15 I12 I8'),
                    ('Summary','H13'),('Outstanding','AJ53 AI53 O43 K43 P43 Q42'))

    def test_trace_bank(self):
        """Verify statement, book and pending-item paths behind the bank difference."""
        self.verify_trace(("Accounts","X12 N12 N11 N9"))
        self.verify_trace(("Accounts","N12 N8 AM10"),("Ledger","UK9 U103 E103"))
        self.verify_trace(("Accounts","N12 N11 N10 AM12"),("Ledger","UK36 AB103 U103 E103"))
        self.verify_trace(("Accounts","N12 N11 N10 AM14"),("Outstanding","BA38 V14 U14 L14"))

    def test_parse_references(self):
        """Check quoted literals, sheet boundaries, range membership and broken references."""
        self.assertEqual(list(find_parents('Ledger','IF(A3="X99",\'Assets&Inventory\'!$AX$10,0)')),
                         ['Ledger!A3','Assets&Inventory!AX10'])
        self.assertFalse(covers_target('Ledger!TF9:TU48','Ledger!TV28'))
        self.assertFalse(covers_target('Ledger!TF9:TU48','Summary!TT28'))
        self.assertIn('broken reference',self.trace.find_dependencies('Ledger!FP66')[1])

    @unittest.skipUnless(os.getenv('WORKBOOK'),'private workbook optional')
    def test_resolve_dynamic_references(self):
        """Verify contextual labels, visible input evidence and cached dynamic references."""
        self.assertIn("Difference",self.trace.read_context("Accounts!N12"))
        self.assertIn("visible light-blue",self.trace.format_label("Accounts!N9"))
        self.assertIn("Date Shows",self.trace.read_context("Ledger!E103"))
        self.assertIn("Undeposited Checks",self.trace.read_context("Outstanding!AJ54"))
        self.assertIn("Cash",self.trace.read_context("Summary!H14"))
        self.assertIn("Checks",self.trace.read_context("BalanceStmt!I9"))
        links=' '.join('HS'+str(ledger_row) for ledger_row in range(76,103))
        self.verify_trace(('Outstanding','Q42'),('Ledger',links+' HR103 U103 E103'))
        self.verify_trace(('Outstanding','K42 AC42'),('Ledger','C76 AO76 AH76'))
        self.assertIn('unresolved INDIRECT',self.trace.find_dependencies('Outstanding!AC43')[1])
        for key in ['Ledger!AH103','Ledger!E103','Outstanding!K14']:
            self.assertIn('visible light-blue',self.trace.format_label(key))

if __name__=='__main__':
    unittest.main()
