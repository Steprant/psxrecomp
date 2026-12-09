# Entry point of the PSXRecomp Android smoke-test program.
# Original code for this repository. MIPS I, no BIOS calls after entry.
	.set noreorder
	.section .text.start, "ax"
	.globl _start
_start:
	# Mask CPU interrupts: the program polls I_STAT itself.
	mfc0	$t0, $12
	nop
	li	$t1, ~1
	and	$t0, $t0, $t1
	mtc0	$t0, $12
	nop

	la	$sp, __stack_top
	move	$gp, $zero

	# Clear .bss.
	la	$t0, __bss_start
	la	$t1, __bss_end
1:	beq	$t0, $t1, 2f
	nop
	sw	$zero, 0($t0)
	b	1b
	addiu	$t0, $t0, 4
2:
	jal	main
	nop
3:	b	3b
	nop
