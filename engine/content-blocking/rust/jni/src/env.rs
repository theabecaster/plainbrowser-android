//! The few calls of the JVM that the blocker needs, by their place in the table that the JNI specification fixes
//! (https://docs.oracle.com/en/java/javase/17/docs/specs/jni/functions.html). A binding crate would be a dependency for seven of them.

use super::{BAD_CALL, Failure, TOO_LONG};
use std::ffi::c_void;
use std::marker::PhantomData;

const GET_OBJECT_ARRAY_ELEMENT: usize = 173;
const GET_ARRAY_LENGTH: usize = 171;
const NEW_BYTE_ARRAY: usize = 176;
const GET_BYTE_ARRAY_REGION: usize = 200;
const SET_BYTE_ARRAY_REGION: usize = 208;
const GET_DIRECT_BUFFER_ADDRESS: usize = 230;
const GET_DIRECT_BUFFER_CAPACITY: usize = 231;

type Table = [*const c_void; 233];

/// The thread's environment, as the JVM hands it to a call. Good for that call alone: it is neither Copy nor Send.
#[repr(transparent)]
pub struct Env(*const *const Table);

#[repr(transparent)]
#[derive(Clone, Copy)]
pub struct ByteArray(*mut c_void, PhantomData<*mut u8>);

#[repr(transparent)]
#[derive(Clone, Copy)]
pub struct ObjectArray(*mut c_void);

/// A `java.nio.ByteBuffer`. Not Copy: [Env::direct] lends its memory for as long as this is there, which is the call.
#[repr(transparent)]
pub struct Buffer(*mut c_void);

/// A parameter that nobody reads: the class, the JVM.
#[repr(transparent)]
pub struct Unused(#[allow(dead_code)] *mut c_void);

impl Env {
    fn function(&self, place: usize) -> *const c_void {
        // SAFETY: the JVM gave this pointer to the running call. It points to its table, which has 233 entries since JNI 1.6.
        unsafe { (**self.0)[place] }
    }

    fn length(&self, array: *mut c_void) -> Result<usize, Failure> {
        if array.is_null() {
            return Err(Failure(BAD_CALL));
        }
        // SAFETY: entry 171 is GetArrayLength with this signature, and `array` is an array of the running call and not null.
        let length = unsafe {
            let get: extern "system" fn(*const *const Table, *mut c_void) -> i32 = std::mem::transmute(self.function(GET_ARRAY_LENGTH));
            get(self.0, array)
        };
        usize::try_from(length).map_err(|_| Failure(BAD_CALL))
    }

    /// A copy of the array, if it is no longer than `most`.
    pub fn bytes(&self, array: ByteArray, most: usize) -> Result<Vec<u8>, Failure> {
        let (bytes, is_cut) = self.beginning(array, most)?;
        if is_cut { Err(Failure(TOO_LONG)) } else { Ok(bytes) }
    }

    /// A copy of the first `most` bytes of the array, and whether it goes on.
    pub fn beginning(&self, array: ByteArray, most: usize) -> Result<(Vec<u8>, bool), Failure> {
        let whole = self.length(array.0)?;
        let length = whole.min(most);
        let mut bytes = vec![0u8; length];
        // SAFETY: entry 200 is GetByteArrayRegion with this signature. It writes `length` bytes, no more than the array has, and there is
        // room for them. A length came from the JVM as an i32, so this one fits too.
        unsafe {
            let get: extern "system" fn(*const *const Table, *mut c_void, i32, i32, *mut u8) =
                std::mem::transmute(self.function(GET_BYTE_ARRAY_REGION));
            get(self.0, array.0, 0, length as i32, bytes.as_mut_ptr());
        }
        Ok((bytes, whole > most))
    }

    /// The memory of a direct buffer, all of it, wherever its position is. Other buffers are refused.
    pub fn direct<'a>(&self, buffer: &'a Buffer) -> Result<&'a [u8], Failure> {
        if buffer.0.is_null() {
            return Err(Failure(BAD_CALL));
        }
        // SAFETY: entries 230 and 231 are GetDirectBufferAddress and GetDirectBufferCapacity with these signatures, and `buffer` is a
        // ByteBuffer of the running call (BlockerNative.kt declares it so) and not null.
        let (at, length) = unsafe {
            let address: extern "system" fn(*const *const Table, *mut c_void) -> *const u8 = std::mem::transmute(self.function(GET_DIRECT_BUFFER_ADDRESS));
            let capacity: extern "system" fn(*const *const Table, *mut c_void) -> i64 = std::mem::transmute(self.function(GET_DIRECT_BUFFER_CAPACITY));
            (address(self.0, buffer.0), capacity(self.0, buffer.0))
        };
        let length = usize::try_from(length).map_err(|_| Failure(BAD_CALL))?;
        if at.is_null() {
            return Err(Failure(BAD_CALL));
        }
        // SAFETY: the JVM says that `length` bytes are there. The call holds the buffer, so they stay until it returns. Nobody writes to them:
        // EngineFiles.kt gives either a map of the installed app's own file, which Android never changes in place, or a buffer that it filled
        // before the call and that no other thread has.
        Ok(unsafe { std::slice::from_raw_parts(at, length) })
    }

    /// Copies of the arrays in an array, if there are no more than `most`.
    pub fn byte_arrays(&self, array: ObjectArray, most: usize) -> Result<Vec<Vec<u8>>, Failure> {
        let length = self.length(array.0)?;
        if length > most {
            return Err(Failure(TOO_LONG));
        }
        (0..length as i32)
            .map(|n| {
                // SAFETY: entry 173 is GetObjectArrayElement with this signature, and `n` is inside the array. BlockerNative.kt declares
                // the parameter as Array<ByteArray>, so each element is a byte array or null, and `bytes` refuses null.
                let element = unsafe {
                    let get: extern "system" fn(*const *const Table, *mut c_void, i32) -> *mut c_void =
                        std::mem::transmute(self.function(GET_OBJECT_ARRAY_ELEMENT));
                    get(self.0, array.0, n)
                };
                self.bytes(ByteArray(element, PhantomData), usize::MAX)
            })
            .collect()
    }

    /// A new array with these bytes. Null only when the JVM has no room; then its own error is waiting in the caller.
    pub fn array(&self, bytes: &[u8]) -> ByteArray {
        let Ok(length) = i32::try_from(bytes.len()) else { return ByteArray(std::ptr::null_mut(), PhantomData) };
        // SAFETY: entries 176 and 208 are NewByteArray and SetByteArrayRegion with these signatures. The second one reads `length` bytes,
        // which is all of `bytes`, into an array made with that length.
        unsafe {
            let new: extern "system" fn(*const *const Table, i32) -> *mut c_void = std::mem::transmute(self.function(NEW_BYTE_ARRAY));
            let array = new(self.0, length);
            if !array.is_null() {
                let set: extern "system" fn(*const *const Table, *mut c_void, i32, i32, *const u8) =
                    std::mem::transmute(self.function(SET_BYTE_ARRAY_REGION));
                set(self.0, array, 0, length, bytes.as_ptr());
            }
            ByteArray(array, PhantomData)
        }
    }
}
