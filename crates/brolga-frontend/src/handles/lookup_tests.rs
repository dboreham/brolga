//! Tests of the class a lookup is of, in the generated search methods. A program can have
//! hundreds of classes that make lookups and thousands to search, so a search tests only for the
//! few classes that are answered unlike most.
//!
//! Local 0 of every method here is the lookup. Its class is one of the program's lookup classes.

use ristretto_classfile::attributes::Instruction;

use super::{
    LOOKUP,
    assembler::{Builder, Code},
};
use crate::FrontendError;

/// The most tests around one body. Each adds ten bytes that the branches before it jump over, and a
/// branch reaches 32,767.
const MOST_NESTED: usize = 1000;

/// Pushes the lookup's class and the class `lookup`.
fn push_both(builder: &mut Builder, code: &mut Code, lookup: &str) -> Result<(), FrontendError> {
    code.push(Instruction::Aload_0);
    let method = builder.method_ref(LOOKUP, "lookupClass", "()Ljava/lang/Class;", false)?;
    code.push(Instruction::Invokevirtual(method));
    let class = builder.class(lookup)?;
    code.push(Instruction::Ldc_w(class));
    Ok(())
}

/// Runs `body`, which ends the method, if the lookup is of one of the classes `these`, where
/// `others` are the rest of the lookup classes.
pub(super) fn when_one_of(
    builder: &mut Builder,
    code: &mut Code,
    these: &[&str],
    others: &[&str],
    body: Code,
) -> Result<(), FrontendError> {
    if these.len() <= others.len() || others.len() > MOST_NESTED {
        for lookup in these {
            push_both(builder, code, lookup)?;
            code.when_same(Code(body.0.clone()));
        }
        return Ok(());
    }
    let mut body = body;
    for lookup in others {
        let mut unlike = Code::default();
        push_both(builder, &mut unlike, lookup)?;
        unlike.unless_same(body);
        body = unlike;
    }
    code.0.extend(body.0);
    Ok(())
}

/// Ends the method with the code of the case that has the lookup's class. The cases together have
/// every lookup class, each once.
pub(super) fn by_lookup(
    builder: &mut Builder,
    code: &mut Code,
    mut cases: Vec<(Vec<&str>, Code)>,
) -> Result<(), FrontendError> {
    // The first of the largest, so that the code does not depend on how the sort breaks ties.
    let most = (0..cases.len())
        .rev()
        .max_by_key(|&i| cases[i].0.len())
        .expect("a lookup has a class");
    let (_, rest) = cases.remove(most);
    for (lookups, body) in cases {
        for lookup in lookups {
            push_both(builder, code, lookup)?;
            code.when_same(Code(body.0.clone()));
        }
    }
    code.0.extend(rest.0);
    Ok(())
}
