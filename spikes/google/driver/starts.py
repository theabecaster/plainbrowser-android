"""starts.py <warm-ups> <starts>: reads the lines of StartActivity and prints, for each way, the middle and the tail of every number in milliseconds."""
import re
import sys
from collections import defaultdict
from statistics import median

lines = sys.stdin.read().splitlines()
warm, wanted = int(sys.argv[1]), int(sys.argv[2])
if len(lines) != warm + wanted or not all(line.endswith(" end") for line in lines):
    sys.exit(f"FAILED: {len(lines)} lines, wanted {warm + wanted}")
numbers = defaultdict(list)
for line in lines[warm:]:
    how = re.search(r"how=(\w+)", line)[1]
    for name, value in re.findall(r"(\w+)=(\d+)", line):
        numbers[how, name].append(int(value) / 1000)
for (how, name), values in sorted(numbers.items()):
    values.sort()
    print(f"{how:12} {name:20} n={len(values):3} median {median(values):7.2f}  p90 {values[int(0.9 * (len(values) - 1) + 0.5)]:7.2f}  max {values[-1]:7.2f}")
