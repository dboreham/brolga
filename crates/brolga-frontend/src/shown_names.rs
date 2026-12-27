//! The names reports show. The library methods the front end puts in place of what a program
//! calls are private to this project, so every report names a method through [`shown_name`].

use crate::{format_calls, regex_calls};

/// The name a report gives the method `owner.name`: what the program calls, for a variant the
/// front end chose or a helper that does a public method's work. Any other name is its own.
/// Never a name to resolve a method by.
pub fn shown_name<'a>(owner: &str, name: &'a str) -> &'a str {
    format_calls::written_name(owner, regex_calls::written_name(owner, name))
}

/// Whether `owner.name` is a step that the program's call does not have: a helper that a
/// variant calls in place of a public method, which it is shown as.
pub fn is_helper(owner: &str, name: &str) -> bool {
    regex_calls::is_helper(owner, name)
}
