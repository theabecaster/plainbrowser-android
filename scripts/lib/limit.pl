#!/usr/bin/perl
# limit.pl <minutes> <command...>: runs a command in a process group of its own and ends the whole group at the limit (124), or when this
# process is asked to stop. Else it ends as the command does.
use strict; use warnings;
my ($minutes, @command) = @ARGV;
my $pid = fork() // die "fork: $!";
if (!$pid) { setpgrp(0, 0); exec { $command[0] } @command or exit 127 }
my $end = sub { my $code = shift; kill "TERM", -$pid; for (1 .. 100) { last unless kill 0, -$pid; waitpid $pid, 1; select undef, undef, undef, 0.1 } kill "KILL", -$pid; exit $code };
$SIG{ALRM} = sub { print STDERR "limit: ended after $minutes minutes\n"; $end->(124) };
$SIG{$_} = sub { $end->(143) } for qw(TERM INT HUP);
alarm($minutes * 60);
waitpid $pid, 0;
exit($? & 127 ? 128 + ($? & 127) : $? >> 8);
