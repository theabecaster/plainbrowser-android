#!/bin/zsh
# Fails when a line that git leaves in an unfinished merge stands in a file. A part of scripts/lint-contract.sh. The copy on a test Mac has no git,
# so this looks at the files themselves. A line of seven "=" alone is a heading in some texts and does not count.
cd ${0:A:h:h:h}
found=$(grep -rnIE '^(<{7}|\|{7}|>{7})( |$)' . --exclude-dir={build,.git,.gradle,.claude,.kotlin,.ios-ref,node_modules} | cut -c1-120)
[[ -z $found ]] && { print "merge-leftovers: none"; exit 0 }
print -u2 "merge-leftovers: an unfinished merge:\n$found"
exit 1
