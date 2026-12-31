#!/usr/bin/perl
# Runs one emulator and never outlives the shell that asked for it: scripts/lib/avd.zsh starts it.
#   avd-guard.pl <pid of that shell> <log file> <seconds from TERM to KILL> <command...>
# When the shell is gone (a KILL too) or this process gets TERM, INT or HUP, it stops exactly the process it started.
# Ends with 0 when it stopped it, with 70 when that process had ended by itself before.
use strict; use warnings; use POSIX ":sys_wait_h"; use Fcntl;
my ($shell, $log, $patience, @command) = @ARGV;
my $stop = 0;
$SIG{$_} = sub { $stop = 1 } for qw(TERM INT HUP);
exit 1 if getppid() != $shell;
my $pid = fork() // die "fork: $!";
if (!$pid) {
    $SIG{$_} = "DEFAULT" for qw(TERM INT HUP);
    open STDIN, "<", "/dev/null";
    unlink $log;      # our own old one, or a link: never what it points to
    sysopen my $out, $log, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600 or die "$log: $!";
    open STDOUT, ">&", $out;
    open STDERR, ">&", \*STDOUT;
    exec { $command[0] } @command or exit 127;
}
sub ended { my $r = waitpid($pid, WNOHANG); return $r == $pid || $r == -1 }
until ($stop || getppid() != $shell) {
    exit 70 if ended();
    select undef, undef, undef, 0.1;
}
exit 70 if ended();
kill "TERM", $pid;
for (1 .. $patience * 10) { exit 0 if ended(); select undef, undef, undef, 0.1 }
kill "KILL", $pid;
for (1 .. 30) { exit 0 if ended(); select undef, undef, undef, 0.1 }
exit 71;      # it hangs in the kernel; whoever asked looks for it itself
