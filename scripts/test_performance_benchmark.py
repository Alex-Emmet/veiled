"""Check that operation distributions stay distinct from repeated workload totals."""

import contextlib
import io
import json
import pathlib
import runpy
import tempfile
import types
import unittest

compare = runpy.run_path(str(pathlib.Path(__file__).with_name("performance-benchmark.py")))["compare"]


class BenchmarkComparisonTest(unittest.TestCase):
    def test_pools_operation_counts_and_retains_workload_totals(self):
        with tempfile.TemporaryDirectory() as temporary:
            runs = []
            for i, count in enumerate((1, 9)):
                buckets = [0] * 24
                buckets[20 if i == 0 else 10] = count
                run = {
                    "environment": {"workload": "routing", "participants": 16, "cache": "warm"},
                    "report": {"stages": [{"stage": "NAVIGATION_SEARCH", "executionDurationNanos": 1000000 if i == 0 else 9000,
                        "queueWaitNanos": 0, "wallDurationNanos": 0,
                        "execution": {"count": count, "histogram": buckets}}]},
                }
                path = pathlib.Path(temporary) / f"run-{i}.json"
                path.write_text(json.dumps(run))
                runs.append(path)
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                compare(types.SimpleNamespace(runs=runs))
            self.assertIn("run totals NAVIGATION_SEARCH executionDurationNanos: median=0.504ms", output.getvalue())
            self.assertIn("operations NAVIGATION_SEARCH execution: n=10 p50<=0.001ms p95<=1.049ms", output.getvalue())
            run["environment"]["cache"] = "cold"
            runs[-1].write_text(json.dumps(run))
            with self.assertRaisesRegex(ValueError, "different environments"):
                compare(types.SimpleNamespace(runs=runs))


if __name__ == "__main__":
    unittest.main()
