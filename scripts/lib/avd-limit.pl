#!/usr/bin/perl
# Runs one command with a time limit: scripts/lib/avd.zsh.   avd-limit.pl <seconds> <command...>
# Ends as the command ends, 128 + the signal when one ended it, and 124 with a sentence when the time was over. Then the command gets a KILL,
# and nobody waits for it: one that hangs in the kernel does not end. It writes into pipes of this process only, so it holds nobody else's open.
use strict; use warnings; use POSIX ":sys_wait_h"; use Time::HiRes qw(time);
my ($limit, @command) = @ARGV;
my $end = time + $limit;
pipe my $out, my $to_out or die "pipe: $!";
pipe my $err, my $to_err or die "pipe: $!";
my $pid = fork() // die "fork: $!";
if (!$pid) {
    open STDOUT, ">&", $to_out;
    open STDERR, ">&", $to_err;
    exec { $command[0] } @command or exit 127;
}
close $to_out; close $to_err;
my %to = (fileno($out) => [$out, \*STDOUT], fileno($err) => [$err, \*STDERR]);
# Hands on what is there, for at most this many seconds. A server that the command leaves behind may keep the pipes open: its end is not awaited.
sub hand_on {
    my $wait = shift;
    while (%to) {
        my $ready = "";
        vec($ready, $_, 1) = 1 for keys %to;
        my $n = select $ready, undef, undef, $wait;
        return if $n <= 0;
        for my $fd (grep { vec $ready, $_, 1 } keys %to) {
            my $got = sysread $to{$fd}[0], my $part, 65536;
            if (!$got) { delete $to{$fd}; next }
            my $at = 0;
            while ($at < $got) { $at += syswrite($to{$fd}[1], $part, $got - $at, $at) // exit 1 }
        }
        return if time >= $end;
    }
    select undef, undef, undef, $wait;
}
$SIG{$_} = sub { kill "TERM", $pid; exit 143 } for qw(TERM INT HUP);
while (1) {
    my $done = waitpid $pid, WNOHANG;
    if ($done) {
        my $code = $?;
        hand_on(0);
        exit($code & 127 ? 128 + ($code & 127) : $code >> 8);
    }
    last if time >= $end;
    hand_on(0.01);
}
kill "KILL", $pid;
print STDERR "avd: \"@command[0 .. ($#command < 3 ? $#command : 3)]\" did not answer in $limit s\n";
exit 124;
