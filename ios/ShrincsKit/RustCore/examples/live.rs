//! Runs one request against the core: `cargo run --release --example live -- '<json>'`.
fn main() {
    let request = std::env::args().nth(1).expect("a JSON request");
    let start = std::time::Instant::now();
    let answer = shrincs_core::handle(&request);
    eprintln!("took {:?}", start.elapsed());
    println!("{}", serde_json::to_string_pretty(&answer).unwrap());
}
